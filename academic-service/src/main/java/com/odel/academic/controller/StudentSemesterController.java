package com.odel.academic.controller;

import com.odel.academic.dto.StudentSemesterDtos.SemesterCard;
import com.odel.academic.service.StudentSemesterService;
import com.odel.common.security.Access;
import com.odel.common.security.CurrentUserArg;
import com.odel.common.security.Role;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** B11: the student's "Semester closed" card (or "Congratulations" once she has graduated). */
@RestController
@RequestMapping("/api/v1/academic/me")
public class StudentSemesterController {
    private final StudentSemesterService cards;

    public StudentSemesterController(StudentSemesterService cards) {
        this.cards = cards;
    }

    @GetMapping("/semester-summary")
    public SemesterCard card(CurrentUserArg.Holder cu) {
        Access.require(cu.user(), Role.STUDENT);
        return cards.card(cu.user().userId());
    }
}
