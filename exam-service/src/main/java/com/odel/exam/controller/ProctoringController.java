package com.odel.exam.controller;

import com.odel.common.security.CurrentUserArg;
import com.odel.exam.dto.ProctorDtos.DecisionIn;
import com.odel.exam.dto.ProctorDtos.OnlineExams;
import com.odel.exam.dto.ProctorDtos.OutcomeIn;
import com.odel.exam.dto.ProctorDtos.Queue;
import com.odel.exam.dto.ProctorDtos.RulesIn;
import com.odel.exam.dto.ProctorDtos.RulesView;
import com.odel.exam.dto.ProctorDtos.SittingDetail;
import com.odel.exam.service.OnlineRulesService;
import com.odel.exam.service.ProctorReviewService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Online exam rules (PR-03) and the proctoring review (PR-01, PR-02, PR-02b, PR-04) for exam officers (B10). */
@RestController
@RequestMapping("/api/v1/exam")
public class ProctoringController {
    private final OnlineRulesService rules;
    private final ProctorReviewService review;

    public ProctoringController(OnlineRulesService rules, ProctorReviewService review) {
        this.rules = rules;
        this.review = review;
    }

    @GetMapping("/exams/{id}/online-rules")
    public RulesView rules(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return rules.rules(cu.user(), id);
    }

    @PutMapping("/exams/{id}/online-rules")
    public RulesView saveRules(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody(required = false) RulesIn in) {
        return rules.save(cu.user(), id, in);
    }

    @GetMapping("/proctoring/exams")
    public OnlineExams exams(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID semesterId) {
        return review.exams(cu.user(), semesterId);
    }

    @GetMapping("/proctoring/exams/{examId}/sittings")
    public Queue queue(CurrentUserArg.Holder cu, @PathVariable UUID examId, @RequestParam(required = false) String filter,
                       @RequestParam(required = false) String q, @RequestParam(defaultValue = "0") int page,
                       @RequestParam(defaultValue = "25") int size) {
        return review.queue(cu.user(), examId, filter, q, page, size);
    }

    @GetMapping("/proctoring/sittings/{id}")
    public SittingDetail sitting(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return review.sitting(cu.user(), id);
    }

    @PostMapping("/proctoring/sittings/{id}/decision")
    public SittingDetail decide(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody(required = false) DecisionIn in) {
        return review.decide(cu.user(), id, in);
    }

    @PostMapping("/proctoring/sittings/{id}/outcome")
    public SittingDetail outcome(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody(required = false) OutcomeIn in) {
        return review.outcome(cu.user(), id, in);
    }
}
