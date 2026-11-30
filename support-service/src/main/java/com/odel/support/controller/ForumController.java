package com.odel.support.controller;

import com.odel.common.PageResponse;
import com.odel.common.security.CurrentUserArg;
import com.odel.support.dto.ForumDtos.*;
import com.odel.support.service.Callers;
import com.odel.support.service.ForumService;
import com.odel.support.service.ModerationService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** Course forums (F-01 … F-04, FM-00 … FM-04). */
@RestController
@RequestMapping("/api/v1/support/forums")
public class ForumController {
    private final Callers callers;
    private final ForumService forums;
    private final ModerationService moderation;

    public ForumController(Callers callers, ForumService forums, ModerationService moderation) {
        this.callers = callers;
        this.forums = forums;
        this.moderation = moderation;
    }

    @GetMapping
    public PageResponse<ForumView> mine(CurrentUserArg.Holder cu,
                                        @RequestParam(required = false) String q,
                                        @RequestParam(defaultValue = "0") int page,
                                        @RequestParam(defaultValue = "50") int size) {
        return forums.myForums(callers.of(cu.user()), q, page, size);
    }

    @GetMapping("/courses/{courseId}")
    public ForumView forCourse(CurrentUserArg.Holder cu, @PathVariable UUID courseId, @RequestParam(required = false) UUID semesterId) {
        return forums.openForCourse(callers.of(cu.user()), courseId, semesterId);
    }

    @GetMapping("/conduct")
    public PageResponse<ConductRow> conduct(CurrentUserArg.Holder cu,
                                            @RequestParam(defaultValue = "0") int page,
                                            @RequestParam(defaultValue = "25") int size) {
        return moderation.conduct(callers.of(cu.user()), page, size);
    }

    @GetMapping("/{forumId}")
    public ForumView forum(CurrentUserArg.Holder cu, @PathVariable UUID forumId) {
        return forums.forum(callers.of(cu.user()), forumId);
    }

    @GetMapping("/{forumId}/threads")
    public PageResponse<ThreadView> threads(CurrentUserArg.Holder cu, @PathVariable UUID forumId,
                                            @RequestParam(required = false) String filter,
                                            @RequestParam(required = false) String q,
                                            @RequestParam(defaultValue = "0") int page,
                                            @RequestParam(defaultValue = "20") int size) {
        return forums.threads(callers.of(cu.user()), forumId, filter, q, page, size);
    }

    @PostMapping("/{forumId}/threads")
    public ResponseEntity<ThreadView> newThread(CurrentUserArg.Holder cu, @PathVariable UUID forumId, @RequestBody ThreadIn in) {
        ThreadView thread = forums.newThread(callers.of(cu.user()), forumId, in);
        return ResponseEntity.status(HttpStatus.CREATED).body(thread);
    }

    @GetMapping("/{forumId}/reports")
    public PageResponse<ReportedPost> reports(CurrentUserArg.Holder cu, @PathVariable UUID forumId,
                                              @RequestParam(required = false) String status,
                                              @RequestParam(defaultValue = "0") int page,
                                              @RequestParam(defaultValue = "20") int size) {
        return moderation.reported(callers.of(cu.user()), forumId, status, page, size);
    }

    @GetMapping("/threads/{threadId}")
    public ThreadPage thread(CurrentUserArg.Holder cu, @PathVariable UUID threadId,
                             @RequestParam(defaultValue = "0") int page,
                             @RequestParam(defaultValue = "50") int size) {
        return forums.thread(callers.of(cu.user()), threadId, page, size);
    }

    @PutMapping("/threads/{threadId}")
    public ThreadView settings(CurrentUserArg.Holder cu, @PathVariable UUID threadId, @RequestBody ThreadSettingsIn in) {
        return forums.settings(callers.of(cu.user()), threadId, in);
    }

    @PostMapping("/threads/{threadId}/posts")
    public ResponseEntity<PostView> reply(CurrentUserArg.Holder cu, @PathVariable UUID threadId, @RequestBody PostIn in) {
        PostView post = forums.reply(callers.of(cu.user()), threadId, in);
        return ResponseEntity.status(HttpStatus.CREATED).body(post);
    }

    @PostMapping("/threads/{threadId}/follow")
    public FollowView follow(CurrentUserArg.Holder cu, @PathVariable UUID threadId) {
        return forums.follow(callers.of(cu.user()), threadId);
    }

    @DeleteMapping("/threads/{threadId}/follow")
    public FollowView unfollow(CurrentUserArg.Holder cu, @PathVariable UUID threadId) {
        return forums.unfollow(callers.of(cu.user()), threadId);
    }

    @PostMapping("/posts/{postId}/report")
    public Done report(CurrentUserArg.Holder cu, @PathVariable UUID postId, @RequestBody ReportIn in) {
        return moderation.report(callers.of(cu.user()), postId, in);
    }

    @PostMapping("/posts/{postId}/hide")
    public PostView hide(CurrentUserArg.Holder cu, @PathVariable UUID postId, @RequestBody ReasonIn in) {
        return moderation.hide(callers.of(cu.user()), postId, in);
    }

    @PostMapping("/posts/{postId}/restore")
    public PostView restore(CurrentUserArg.Holder cu, @PathVariable UUID postId) {
        return moderation.restore(callers.of(cu.user()), postId);
    }

    @PostMapping("/posts/{postId}/dismiss")
    public ResponseEntity<Void> dismiss(CurrentUserArg.Holder cu, @PathVariable UUID postId) {
        moderation.dismiss(callers.of(cu.user()), postId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/posts/{postId}/warn")
    public ResponseEntity<Void> warn(CurrentUserArg.Holder cu, @PathVariable UUID postId, @RequestBody WarnIn in) {
        moderation.warn(callers.of(cu.user()), postId, in);
        return ResponseEntity.noContent().build();
    }
}
