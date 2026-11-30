package com.odel.assessment.service;

import com.odel.assessment.config.AssessmentProperties;
import com.odel.assessment.entity.Assessment;
import com.odel.assessment.entity.Submission;
import com.odel.assessment.entity.SubmissionSource;
import com.odel.assessment.entity.SubmissionText;
import com.odel.assessment.repository.AssessmentRepository;
import com.odel.assessment.repository.SubmissionRepository;
import com.odel.assessment.repository.SubmissionSourceRepository;
import com.odel.assessment.repository.SubmissionTextRepository;
import com.odel.common.files.StoredFiles;
import com.odel.common.tenancy.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Array;
import java.time.Clock;
import java.util.*;

/**
 * The originality check, run in the background after each upload. The upload's text is cut into 5-word shingles; their hashes are
 * stored per course, and one indexed query per upload finds the other submissions of the same course (this session and earlier ones,
 * never the same student's) that share them. Nothing is compared pair by pair across the university.
 */
@Service
public class OriginalityService {
    private static final Logger log = LoggerFactory.getLogger(OriginalityService.class);
    static final int BATCH = 20;
    static final long MAX_BYTES = 50L * 1024 * 1024;
    private final SubmissionRepository submissions;
    private final SubmissionTextRepository texts;
    private final SubmissionSourceRepository sources;
    private final AssessmentRepository assessments;
    private final StoredFiles files;
    private final JdbcTemplate jdbc;
    private final AssessmentProperties props;
    private final TransactionTemplate tx;
    private final Clock clock;

    public OriginalityService(SubmissionRepository submissions, SubmissionTextRepository texts, SubmissionSourceRepository sources,
                              AssessmentRepository assessments, StoredFiles files, JdbcTemplate jdbc, AssessmentProperties props,
                              TransactionTemplate tx, Clock clock) {
        this.submissions = submissions;
        this.texts = texts;
        this.sources = sources;
        this.assessments = assessments;
        this.files = files;
        this.jdbc = jdbc;
        this.props = props;
        this.tx = tx;
        this.clock = clock;
    }

    /** One source an upload matched and how many of the upload's shingles it shares. */
    record Match(UUID submissionId, int shared) {}

    /** Checks up to 20 waiting uploads of the current university; returns how many were checked. */
    public int checkWaiting() {
        List<UUID> waiting = jdbc.queryForList(
                "select id from submissions where tenant_id = ? and originality_status = 'PENDING' order by submitted_at limit " + BATCH,
                UUID.class, TenantContext.require());
        for (UUID submissionId : waiting) {
            check(submissionId);
        }
        return waiting.size();
    }

    /** Reads the file (outside any transaction), then stores its shingles and what it matched. */
    void check(UUID submissionId) {
        Submission submission = submissions.findInTenant(submissionId).orElse(null);
        if (submission == null || !"PENDING".equals(submission.getOriginalityStatus())) {
            return;
        }
        String text;
        try {
            byte[] bytes = files.read(submission.getFileKey(), MAX_BYTES);
            text = TextExtractor.text(submission.getFileName(), bytes);
        } catch (Exception e) {
            log.warn("Originality: could not read {}: {}", submissionId, e.getMessage());
            tx.executeWithoutResult(status -> finish(submissionId, "FAILED", null, false));
            return;
        }
        String readText = text;
        tx.executeWithoutResult(status -> store(submissionId, submission.getFileKey(), readText));
    }

    private void store(UUID submissionId, String fileKey, String text) {
        Submission submission = submissions.findInTenant(submissionId).orElse(null);
        // A new upload while we were reading: the next run checks the new file.
        if (submission == null || !fileKey.equals(submission.getFileKey())) {
            return;
        }
        long[] hashes = Originality.shingles(Originality.words(text));
        Set<Long> distinct = Originality.distinct(hashes);
        if (distinct.isEmpty()) {
            finish(submissionId, "NO_TEXT", null, false);
            return;
        }
        saveText(submission, text);
        saveShingles(submission, distinct);
        int matched = matchedCount(submission, distinct);
        int percent = Originality.percent(matched, distinct.size());
        saveSources(submission, topMatches(submission, distinct), distinct.size());
        finish(submissionId, "DONE", percent, percent >= props.flagPercent());
    }

    private void finish(UUID submissionId, String status, Integer percent, boolean flagged) {
        Submission submission = submissions.findInTenant(submissionId).orElse(null);
        if (submission == null) {
            return;
        }
        submission.setOriginalityStatus(status);
        submission.setSimilarityPercent(percent);
        submission.setFlagged(flagged);
        submission.setCheckedAt(clock.instant());
        submissions.save(submission);
    }

    private void saveText(Submission submission, String text) {
        SubmissionText row = new SubmissionText();
        row.setSubmissionId(submission.getId());
        row.setBody(text.replace("\u0000", ""));
        texts.save(row);
    }

    private void saveShingles(Submission submission, Set<Long> distinct) {
        List<Object[]> rows = new ArrayList<>();
        for (Long hash : distinct) {
            rows.add(new Object[]{submission.getTenantId(), submission.getCourseId(), submission.getId(), submission.getStudentId(), hash});
        }
        jdbc.batchUpdate("insert into submission_shingles (tenant_id, course_id, submission_id, student_id, hash) values (?, ?, ?, ?, ?)", rows);
    }

    /** How many of the upload's shingles appear in any other student's work of the course (one indexed query). */
    private int matchedCount(Submission submission, Set<Long> distinct) {
        Integer count = jdbc.query(con -> {
            var statement = con.prepareStatement("""
                    select count(distinct hash) from submission_shingles
                    where tenant_id = ? and course_id = ? and hash = any(?) and student_id <> ?""");
            statement.setObject(1, submission.getTenantId());
            statement.setObject(2, submission.getCourseId());
            statement.setArray(3, hashArray(con, distinct));
            statement.setObject(4, submission.getStudentId());
            return statement;
        }, result -> result.next() ? result.getInt(1) : 0);
        return count == null ? 0 : count;
    }

    /** The three submissions sharing the most shingles with the upload. */
    private List<Match> topMatches(Submission submission, Set<Long> distinct) {
        return jdbc.query(con -> {
            var statement = con.prepareStatement("""
                    select submission_id, count(*) as shared from submission_shingles
                    where tenant_id = ? and course_id = ? and hash = any(?) and student_id <> ?
                    group by submission_id order by shared desc limit 3""");
            statement.setObject(1, submission.getTenantId());
            statement.setObject(2, submission.getCourseId());
            statement.setArray(3, hashArray(con, distinct));
            statement.setObject(4, submission.getStudentId());
            return statement;
        }, (result, row) -> new Match(result.getObject(1, UUID.class), result.getInt(2)));
    }

    private static Array hashArray(java.sql.Connection con, Set<Long> distinct) throws java.sql.SQLException {
        return con.createArrayOf("bigint", distinct.toArray(new Long[0]));
    }

    private void saveSources(Submission submission, List<Match> matches, int total) {
        if (matches.isEmpty()) {
            return;
        }
        List<UUID> ids = new ArrayList<>();
        for (Match match : matches) {
            ids.add(match.submissionId());
        }
        Map<UUID, Submission> found = new HashMap<>();
        Set<UUID> assessmentIds = new HashSet<>();
        for (Submission other : submissions.findAllInTenant(ids)) {
            found.put(other.getId(), other);
            assessmentIds.add(other.getAssessmentId());
        }
        Map<UUID, Assessment> assessmentsById = new HashMap<>();
        for (Assessment assessment : assessments.findAllInTenant(assessmentIds)) {
            assessmentsById.put(assessment.getId(), assessment);
        }
        List<SubmissionSource> rows = new ArrayList<>();
        int position = 0;
        for (Match match : matches) {
            Submission other = found.get(match.submissionId());
            if (other == null) {
                continue;
            }
            Assessment otherAssessment = assessmentsById.get(other.getAssessmentId());
            SubmissionSource source = new SubmissionSource();
            source.setId(UUID.randomUUID());
            source.setSubmissionId(submission.getId());
            source.setSourceSubmissionId(other.getId());
            source.setLabel(sourceLabel(submission, other, otherAssessment));
            source.setSessionName(otherAssessment == null ? null : otherAssessment.getSessionName());
            source.setPercent(Originality.percent(match.shared(), total));
            source.setPosition(position);
            rows.add(source);
            position++;
        }
        sources.saveAll(rows);
    }

    /** "Grace Eze · Akure Study Centre · Assignment 1" or "Bola Ojo · CSC 201 Assignment 1, 2025/2026". */
    static String sourceLabel(Submission submission, Submission other, Assessment otherAssessment) {
        String title = otherAssessment == null ? "an earlier assignment" : otherAssessment.getTitle();
        String centre = other.getCentreName() == null ? "" : " · " + other.getCentreName();
        if (other.getAssessmentId().equals(submission.getAssessmentId())) {
            return other.getFullName() + centre + " · this assignment";
        }
        String session = otherAssessment == null ? "" : ", " + otherAssessment.getSessionName();
        return other.getFullName() + centre + " · " + title + session;
    }

    /** Clears an earlier check (the student uploaded again). */
    public void forget(UUID submissionId) {
        jdbc.update("delete from submission_shingles where submission_id = ?", submissionId);
        sources.deleteForSubmission(submissionId);
        texts.findInTenant(submissionId).ifPresent(texts::delete);
    }

    /** The matching stretches of the upload's text with the source each came from (up to five, from the top three sources). */
    public List<String[]> passages(UUID submissionId, List<SubmissionSource> top) {
        List<String[]> out = new ArrayList<>();
        SubmissionText own = texts.findInTenant(submissionId).orElse(null);
        if (own == null || top.isEmpty()) {
            return out;
        }
        List<UUID> sourceIds = new ArrayList<>();
        for (SubmissionSource source : top) {
            sourceIds.add(source.getSourceSubmissionId());
        }
        Map<UUID, String> sourceTexts = new HashMap<>();
        for (SubmissionText text : texts.findAllInTenant(sourceIds)) {
            sourceTexts.put(text.getSubmissionId(), text.getBody());
        }
        Set<String> seen = new HashSet<>();
        for (SubmissionSource source : top) {
            String sourceText = sourceTexts.get(source.getSourceSubmissionId());
            if (sourceText == null) {
                continue;
            }
            Set<Long> sourceHashes = Originality.distinct(Originality.shingles(Originality.words(sourceText)));
            for (String passage : Originality.passages(own.getBody(), sourceHashes)) {
                if (out.size() < Originality.MAX_PASSAGES && seen.add(passage)) {
                    out.add(new String[]{passage, source.getLabel()});
                }
            }
        }
        return out;
    }
}
