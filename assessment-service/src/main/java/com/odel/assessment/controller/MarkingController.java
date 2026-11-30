package com.odel.assessment.controller;

import com.odel.assessment.dto.BankDtos.QuestionIn;
import com.odel.assessment.dto.BankDtos.QuestionView;
import com.odel.assessment.dto.MarkingDtos.*;
import com.odel.assessment.dto.QuizDtos.ShortAnswer;
import com.odel.assessment.service.*;
import com.odel.common.security.CurrentUserArg;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** Staff work on single items: my marking (MK-00), a submission (MK-02, MK-03), a short answer (MK-05), an extension (MK-04b), a bank question. */
@RestController
@RequestMapping("/api/v1/assessments")
public class MarkingController {
    private final MarkingService marking;
    private final QuizResultsService quizResults;
    private final ExtensionService extensions;
    private final QuestionBankService bank;

    public MarkingController(MarkingService marking, QuizResultsService quizResults, ExtensionService extensions, QuestionBankService bank) {
        this.marking = marking;
        this.quizResults = quizResults;
        this.extensions = extensions;
        this.bank = bank;
    }

    @GetMapping("/marking")
    public MarkingList myMarking(CurrentUserArg.Holder cu) {
        return marking.myMarking(cu.user());
    }

    @GetMapping("/submissions/{id}")
    public SubmissionDetail submission(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return marking.detail(cu.user(), id);
    }

    @PutMapping("/submissions/{id}/mark")
    public SubmissionDetail mark(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody MarkIn in) {
        return marking.mark(cu.user(), id, in);
    }

    @GetMapping("/submissions/{id}/originality")
    public OriginalityReport originality(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return marking.originality(cu.user(), id);
    }

    @PutMapping("/submissions/{id}/originality")
    public OriginalityReport decide(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody OriginalityIn in) {
        return marking.decide(cu.user(), id, in);
    }

    @PutMapping("/attempts/{attemptId}/answers/{questionId}/mark")
    public ShortAnswer markShortAnswer(CurrentUserArg.Holder cu, @PathVariable UUID attemptId, @PathVariable UUID questionId,
                                       @RequestBody com.odel.assessment.dto.QuizDtos.MarkIn in) {
        return quizResults.markShortAnswer(cu.user(), attemptId, questionId, in);
    }

    @PutMapping("/extensions/{id}")
    public ExtensionView decideExtension(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody DecideIn in) {
        return extensions.decide(cu.user(), id, in);
    }

    @PutMapping("/questions/{id}")
    public QuestionView updateQuestion(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody QuestionIn in) {
        return bank.update(cu.user(), id, in);
    }

    @DeleteMapping("/questions/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteQuestion(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        bank.delete(cu.user(), id);
    }
}
