package com.odel.exam.service;

import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.features.FeatureSwitches;
import com.odel.common.security.CurrentUser;
import com.odel.common.tenancy.TenantContext;
import com.odel.exam.dto.BankDtos.CourseView;
import com.odel.exam.dto.ProctorDtos.RulesIn;
import com.odel.exam.dto.ProctorDtos.RulesView;
import com.odel.exam.entity.Exam;
import com.odel.exam.repository.ExamRepository;
import com.odel.exam.repository.OnlineSittingRepository;
import com.odel.exam.service.AccessService.Level;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * PR-03 online exam rules: the exam officer makes a CBT exam "online, proctored" (sat from home in a window) and sets the photo
 * interval, the gap with no photo that raises a flag, the photo size cap, the warnings before the exam is submitted for review, the tab
 * switches allowed and how long photos are kept. The rules are fixed once a student has started.
 */
@Service
public class OnlineRulesService {
    static final int DEFAULT_INTERVAL = 30;
    static final int DEFAULT_GAP = 2;
    static final int DEFAULT_MAX_KB = 300;
    static final int DEFAULT_WARNINGS = 3;
    static final int DEFAULT_TAB_SWITCHES = 1;
    static final int DEFAULT_KEEP_DAYS = 90;

    private final ExamSetupService setup;
    private final ExamRepository exams;
    private final OnlineSittingRepository sittings;
    private final AccessService access;
    private final FeatureSwitches features;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final Clock clock;

    public OnlineRulesService(ExamSetupService setup, ExamRepository exams, OnlineSittingRepository sittings, AccessService access,
                              FeatureSwitches features, AuditService audit, TransactionTemplate tx, Clock clock) {
        this.setup = setup;
        this.exams = exams;
        this.sittings = sittings;
        this.access = access;
        this.features = features;
        this.audit = audit;
        this.tx = tx;
        this.clock = clock;
    }

    /** PR-03 as it stands (every staff member who can see the exam). */
    public RulesView rules(CurrentUser cu, UUID examId) {
        ExamSetupService.Ctx ctx = setup.ctx(cu, examId);
        return view(ctx.exam(), ctx.level() == Level.MANAGE, null);
    }

    /** PR-03 "Save rules": the exam officer of the course or the ODeL admin (audited). */
    public RulesView save(CurrentUser cu, UUID examId, RulesIn in) {
        ExamSetupService.Ctx ctx = setup.ctx(cu, examId);
        access.manage(cu, ctx.course());
        Exam exam = ctx.exam();
        if (in == null) {
            throw ApiException.badRequest("invalid", "Send the rules.");
        }
        if (exam.getMode() != Exam.Mode.CBT) {
            throw new ApiException(HttpStatus.CONFLICT, "not_cbt", "Only a CBT exam (questions on screen) can be sat online.");
        }
        boolean online = in.online() == null ? exam.isOnlineProctored() : in.online();
        if (online) {
            features.require(FeatureSwitches.PROCTORED_EXAMS, "Online proctored exams");
        }
        if (sittings.startedCount(exam.getId()) > 0) {
            throw new ApiException(HttpStatus.CONFLICT, "in_use", "Students have started this exam online. Its rules cannot change now.");
        }
        Exam changed = apply(exam, in, online);
        Map<String, String> problems = problems(changed);
        if (!problems.isEmpty()) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", problems.values().iterator().next(), problems);
        }
        Map<String, Object> before = summary(exam);
        AuditService.Actor actor = access.actor(cu);
        tx.executeWithoutResult(status -> {
            copyRules(changed, exam);
            exam.setUpdatedAt(clock.instant());
            exams.save(exam);
            String summary = (online ? "Set the " + exam.getCourseCode() + " exam to online, proctored" : "Set the " + exam.getCourseCode() + " exam to be sat at the centres");
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "EXAM_ONLINE_RULES_CHANGED", "exam", exam.getId(), summary,
                    before, summary(exam)));
        });
        return view(exam, true, "Online exam rules saved");
    }

    /** The rules asked for, on a copy of the exam (unset values keep the current one, or the default). */
    static Exam apply(Exam exam, RulesIn in, boolean online) {
        Exam copy = new Exam();
        copy.setDurationMinutes(exam.getDurationMinutes());
        copy.setOnlineProctored(online);
        copy.setOpensAt(in.opensAt() != null ? in.opensAt() : exam.getOpensAt());
        copy.setClosesAt(in.closesAt() != null ? in.closesAt() : exam.getClosesAt());
        copy.setSnapshotIntervalSeconds(pick(in.snapshotIntervalSeconds(), exam.getSnapshotIntervalSeconds(), DEFAULT_INTERVAL));
        copy.setSnapshotGapMinutes(pick(in.snapshotGapMinutes(), exam.getSnapshotGapMinutes(), DEFAULT_GAP));
        copy.setSnapshotMaxKb(pick(in.snapshotMaxKb(), exam.getSnapshotMaxKb(), DEFAULT_MAX_KB));
        copy.setMaxWarnings(pick(in.maxWarnings(), exam.getMaxWarnings(), DEFAULT_WARNINGS));
        copy.setAllowedTabSwitches(pickAllowingZero(in.allowedTabSwitches(), exam.getAllowedTabSwitches(), exam.getMaxWarnings(), DEFAULT_TAB_SWITCHES));
        copy.setKeepSnapshotsDays(pick(in.keepSnapshotsDays(), exam.getKeepSnapshotsDays(), DEFAULT_KEEP_DAYS));
        return copy;
    }

    static int pick(Integer asked, int current, int fallback) {
        if (asked != null) {
            return asked;
        }
        if (current > 0) {
            return current;
        }
        return fallback;
    }

    /** Tab switches allowed may be 0; an exam never set up online (max warnings still 0) starts from the default. */
    static int pickAllowingZero(Integer asked, int current, int currentMaxWarnings, int fallback) {
        if (asked != null) {
            return asked;
        }
        if (currentMaxWarnings > 0) {
            return current;
        }
        return fallback;
    }

    static void copyRules(Exam from, Exam to) {
        to.setOnlineProctored(from.isOnlineProctored());
        to.setOpensAt(from.getOpensAt());
        to.setClosesAt(from.getClosesAt());
        to.setSnapshotIntervalSeconds(from.getSnapshotIntervalSeconds());
        to.setSnapshotGapMinutes(from.getSnapshotGapMinutes());
        to.setSnapshotMaxKb(from.getSnapshotMaxKb());
        to.setMaxWarnings(from.getMaxWarnings());
        to.setAllowedTabSwitches(from.getAllowedTabSwitches());
        to.setKeepSnapshotsDays(from.getKeepSnapshotsDays());
    }

    /** What is wrong with the rules, by field (empty when they are fine). */
    static Map<String, String> problems(Exam rules) {
        Map<String, String> problems = new LinkedHashMap<>();
        if (rules.isOnlineProctored()) {
            if (rules.getOpensAt() == null) {
                problems.put("opensAt", "Choose when the exam opens.");
            }
            if (rules.getClosesAt() == null) {
                problems.put("closesAt", "Choose when the exam closes.");
            }
            boolean bothSet = rules.getOpensAt() != null && rules.getClosesAt() != null;
            if (bothSet && !rules.getClosesAt().isAfter(rules.getOpensAt())) {
                problems.put("closesAt", "The exam must close after it opens.");
            }
            if (bothSet && Duration.between(rules.getOpensAt(), rules.getClosesAt()).toMinutes() < rules.getDurationMinutes()) {
                problems.put("closesAt", "The window is shorter than the exam (" + Labels.duration(rules.getDurationMinutes()) + ").");
            }
        }
        if (rules.getSnapshotIntervalSeconds() < 10 || rules.getSnapshotIntervalSeconds() > 300) {
            problems.put("snapshotIntervalSeconds", "Take a photo every 10 to 300 seconds.");
        }
        if (rules.getSnapshotGapMinutes() < 1 || rules.getSnapshotGapMinutes() > 30) {
            problems.put("snapshotGapMinutes", "Flag a gap of 1 to 30 minutes with no photo.");
        } else if (rules.getSnapshotGapMinutes() * 60 <= rules.getSnapshotIntervalSeconds()) {
            problems.put("snapshotGapMinutes", "The gap that raises a flag must be longer than the time between photos.");
        }
        if (rules.getSnapshotMaxKb() < 50 || rules.getSnapshotMaxKb() > 1000) {
            problems.put("snapshotMaxKb", "A photo may be 50 to 1,000 KB.");
        }
        if (rules.getMaxWarnings() < 1 || rules.getMaxWarnings() > 10) {
            problems.put("maxWarnings", "Allow 1 to 10 warnings before the exam is submitted for review.");
        }
        if (rules.getAllowedTabSwitches() < 0 || rules.getAllowedTabSwitches() > 20) {
            problems.put("allowedTabSwitches", "Allow 0 to 20 tab switches.");
        }
        if (rules.getKeepSnapshotsDays() < 7 || rules.getKeepSnapshotsDays() > 365) {
            problems.put("keepSnapshotsDays", "Keep photos for 7 to 365 days.");
        }
        return problems;
    }

    static Map<String, Object> summary(Exam exam) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("online", exam.isOnlineProctored());
        out.put("opensAt", exam.getOpensAt() == null ? "" : exam.getOpensAt().toString());
        out.put("closesAt", exam.getClosesAt() == null ? "" : exam.getClosesAt().toString());
        out.put("snapshotIntervalSeconds", exam.getSnapshotIntervalSeconds());
        out.put("snapshotGapMinutes", exam.getSnapshotGapMinutes());
        out.put("snapshotMaxKb", exam.getSnapshotMaxKb());
        out.put("maxWarnings", exam.getMaxWarnings());
        out.put("allowedTabSwitches", exam.getAllowedTabSwitches());
        out.put("keepSnapshotsDays", exam.getKeepSnapshotsDays());
        return out;
    }

    RulesView view(Exam exam, boolean canEdit, String message) {
        long started = sittings.startedCount(exam.getId());
        CourseView course = new CourseView(exam.getCourseId(), exam.getCourseCode(), exam.getCourseTitle());
        return new RulesView(
                exam.getId(),
                course,
                exam.getStatus().name(),
                exam.isOnlineProctored(),
                exam.getOpensAt(),
                exam.getClosesAt(),
                Labels.window(exam.getOpensAt(), exam.getClosesAt()),
                exam.getDurationMinutes(),
                pick(null, exam.getSnapshotIntervalSeconds(), DEFAULT_INTERVAL),
                pick(null, exam.getSnapshotGapMinutes(), DEFAULT_GAP),
                pick(null, exam.getSnapshotMaxKb(), DEFAULT_MAX_KB),
                pick(null, exam.getMaxWarnings(), DEFAULT_WARNINGS),
                pickAllowingZero(null, exam.getAllowedTabSwitches(), exam.getMaxWarnings(), DEFAULT_TAB_SWITCHES),
                pick(null, exam.getKeepSnapshotsDays(), DEFAULT_KEEP_DAYS),
                started,
                canEdit && started == 0 && exam.getMode() == Exam.Mode.CBT,
                message);
    }
}
