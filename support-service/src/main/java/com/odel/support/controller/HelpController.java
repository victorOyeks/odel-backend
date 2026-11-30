package com.odel.support.controller;

import com.odel.common.PageResponse;
import com.odel.common.security.CurrentUserArg;
import com.odel.support.dto.HelpDtos.*;
import com.odel.support.service.Callers;
import com.odel.support.service.HelpService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** The help centre (H-01 … H-03, SH-01) and its editors (FQ-01, FQ-02). */
@RestController
@RequestMapping("/api/v1/support/help")
public class HelpController {
    private final Callers callers;
    private final HelpService help;

    public HelpController(Callers callers, HelpService help) {
        this.callers = callers;
        this.help = help;
    }

    @GetMapping("/articles")
    public SearchPage search(CurrentUserArg.Holder cu,
                             @RequestParam(required = false) String q,
                             @RequestParam(required = false) String category,
                             @RequestParam(defaultValue = "false") boolean record,
                             @RequestParam(defaultValue = "0") int page,
                             @RequestParam(defaultValue = "20") int size) {
        return help.search(callers.of(cu.user()), q, category, record, page, size);
    }

    @GetMapping("/articles/{id}")
    public ArticleView article(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return help.article(callers.of(cu.user()), id);
    }

    @PostMapping("/articles/{id}/helpful")
    public VoteResult vote(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody VoteIn in) {
        return help.vote(callers.of(cu.user()), id, in);
    }

    @GetMapping("/manage/articles")
    public PageResponse<ArticleRow> manage(CurrentUserArg.Holder cu,
                                           @RequestParam(required = false) String status,
                                           @RequestParam(required = false) String q,
                                           @RequestParam(defaultValue = "0") int page,
                                           @RequestParam(defaultValue = "25") int size) {
        return help.manage(callers.of(cu.user()), status, q, page, size);
    }

    @PostMapping("/manage/articles")
    public ResponseEntity<ArticleView> create(CurrentUserArg.Holder cu, @RequestBody ArticleIn in) {
        ArticleView view = help.create(callers.of(cu.user()), in);
        return ResponseEntity.status(HttpStatus.CREATED).body(view);
    }

    @PutMapping("/manage/articles/{id}")
    public ArticleView update(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody ArticleIn in) {
        return help.update(callers.of(cu.user()), id, in);
    }

    @PostMapping("/manage/articles/{id}/publish")
    public ArticleView publish(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return help.setPublished(callers.of(cu.user()), id, true);
    }

    @PostMapping("/manage/articles/{id}/unpublish")
    public ArticleView unpublish(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return help.setPublished(callers.of(cu.user()), id, false);
    }

    @DeleteMapping("/manage/articles/{id}")
    public ResponseEntity<Void> delete(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        help.delete(callers.of(cu.user()), id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/manage/no-answer")
    public PageResponse<NoAnswer> noAnswer(CurrentUserArg.Holder cu,
                                           @RequestParam(defaultValue = "0") int page,
                                           @RequestParam(defaultValue = "20") int size) {
        return help.noAnswer(callers.of(cu.user()), page, size);
    }
}
