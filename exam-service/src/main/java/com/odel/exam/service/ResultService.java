package com.odel.exam.service;

import com.odel.exam.dto.PeerDtos.CourseStudent;
import com.odel.exam.entity.Exam;
import com.odel.exam.entity.Result;
import com.odel.exam.entity.Submission;
import com.odel.exam.entity.TheoryAnswer;
import com.odel.exam.repository.ResultRepository;
import com.odel.exam.repository.TheoryAnswerRepository;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.*;

/** One result per student per exam: written as scripts are marked and scores confirmed; B6 reads it. Callers run it inside a transaction. */
@Service
public class ResultService {
    private final ResultRepository results;
    private final TheoryAnswerRepository answers;
    private final Directory directory;
    private final Clock clock;

    public ResultService(ResultRepository results, TheoryAnswerRepository answers, Directory directory, Clock clock) {
        this.results = results;
        this.answers = answers;
        this.directory = directory;
        this.clock = clock;
    }

    /** The class list by student (matric, name, centre), empty when registration-service cannot answer. */
    public Map<UUID, CourseStudent> students(Exam e) {
        Map<UUID, CourseStudent> out = new HashMap<>();
        try {
            for (CourseStudent s : directory.classList(e.getCourseId(), e.getSemesterId())) out.put(s.studentId(), s);
        } catch (RuntimeException ignored) { }
        return out;
    }

    Result upsert(Exam e, UUID studentId, Map<UUID, CourseStudent> list) {
        Result r = results.find(e.getId(), studentId).orElse(null);
        if (r == null) {
            r = new Result();
            r.setId(UUID.randomUUID());
            r.setExamId(e.getId());
            r.setCourseId(e.getCourseId());
            r.setCourseCode(e.getCourseCode());
            r.setSemesterId(e.getSemesterId());
            r.setStudentId(studentId);
            r.setSource(e.getMode() == Exam.Mode.CBT ? Result.Source.CBT : Result.Source.PAPER);
        }
        CourseStudent s = list == null ? null : list.get(studentId);
        if (s != null) {
            r.setMatricNumber(s.matricNumber());
            r.setFullName(s.fullName());
            r.setCentreName(s.centreName());
        }
        r.setMaxScore(e.getTotalMarks());
        r.setUpdatedAt(clock.instant());
        return r;
    }

    /** A CBT script's result: objective + the best N theory marks; waiting while a counted theory answer is unmarked. */
    public Result fromSubmission(Exam e, Submission sub, Map<UUID, CourseStudent> list) {
        Result r = upsert(e, sub.getStudentId(), list);
        List<TheoryAnswer> ta = answers.forSubmission(sub.getId());
        List<Double> marks = new ArrayList<>();
        boolean waiting = false;
        for (TheoryAnswer a : ta) {
            marks.add(a.getMarks());
            if (a.getMarks() == null) waiting = true;
        }
        double theory = Marker.bestOf(marks, e.getTheoryAnswerCount());
        r.setObjective(sub.getObjectiveScore());
        // Boxed on purpose: a ternary mixing Double and double unboxes, and null (no theory section) would throw.
        Double theoryMark = ta.isEmpty() ? (e.getTheoryAnswerCount() > 0 ? Double.valueOf(0.0) : null) : Double.valueOf(theory);
        r.setTheory(theoryMark);
        r.setScore(sub.getObjectiveScore() + theory);
        r.setStatus(waiting ? Result.Status.AWAITING_THEORY : Result.Status.SCORED);
        results.save(r);
        return r;
    }

    public void absent(Exam e, UUID studentId, Map<UUID, CourseStudent> list) {
        Result r = upsert(e, studentId, list);
        r.setStatus(Result.Status.ABSENT);
        r.setObjective(null);
        r.setTheory(null);
        r.setScore(null);
        results.save(r);
    }

    public void paper(Exam e, UUID studentId, Result.Status status, Double score, Map<UUID, CourseStudent> list) {
        Result r = upsert(e, studentId, list);
        r.setStatus(status);
        r.setObjective(null);
        r.setTheory(null);
        r.setScore(status == Result.Status.SCORED ? score : null);
        results.save(r);
    }
}
