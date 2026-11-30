package com.odel.support.service;

import com.odel.common.ApiException;
import com.odel.common.PageResponse;
import com.odel.common.audit.AuditService;
import com.odel.common.security.Role;
import com.odel.common.tenancy.TenantContext;
import com.odel.support.dto.ForumDtos.*;
import com.odel.support.entity.*;
import com.odel.support.repository.*;
import com.odel.support.service.ForumAccess.ForumRole;
import com.odel.support.service.Notifier.Notice;
import com.odel.support.service.Notifier.Recipient;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * Keeping a course forum safe: anyone in it reports a post (F-04); the lecturer and facilitators work through the reported posts
 * (FM-01) and hide, restore, dismiss or warn (FM-02); the ODeL office sees the hides and warnings of the last 30 days (FM-04).
 */
@Service
public class ModerationService {
    private final ForumRepository forums;
    private final ForumThreadRepository threads;
    private final ForumPostRepository posts;
    private final ForumReportRepository reports;
    private final ModerationActionRepository actions;
    private final ForumAccess access;
    private final ForumService forumService;
    private final Notifier notifier;
    private final AuditService audit;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public ModerationService(ForumRepository forums, ForumThreadRepository threads, ForumPostRepository posts, ForumReportRepository reports,
                             ModerationActionRepository actions, ForumAccess access, ForumService forumService, Notifier notifier,
                             AuditService audit, TransactionTemplate transactions, Clock clock) {
        this.forums = forums;
        this.threads = threads;
        this.posts = posts;
        this.reports = reports;
        this.actions = actions;
        this.access = access;
        this.forumService = forumService;
        this.notifier = notifier;
        this.audit = audit;
        this.transactions = transactions;
        this.clock = clock;
    }

    /** A post and its forum, loaded together. */
    record Found(ForumPost post, Forum forum) {}

    /** Reports a post (F-04). Reporting it again changes nothing; one's own post cannot be reported. Moderators get a bell item. */
    public Done report(Caller caller, UUID postId, ReportIn in) {
        String reason = TicketService.trimmed(in.reason());
        if (reason.length() < 3 || reason.length() > 300) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Say what is wrong with the post (3 to 300 characters).",
                    Map.of("reason", "Say what is wrong (3 to 300 characters)."));
        }
        Found found = find(postId);
        ForumRole role = access.roleIn(caller, found.forum());
        if (role == ForumRole.READER) {
            throw ForumAccess.readOnly();
        }
        if (found.post().isHidden() && role != ForumRole.MODERATOR) {
            throw postNotFound();
        }
        if (caller.userId().equals(found.post().getAuthorId())) {
            throw new ApiException(HttpStatus.CONFLICT, "own_post", "You cannot report your own post. Edit or ask a moderator to remove it.");
        }
        Done thanks = new Done("Thanks. A moderator will look at it.");
        if (reports.byReporter(postId, caller.userId()).isPresent()) {
            return thanks;
        }
        ForumReport report = new ForumReport();
        report.setId(UUID.randomUUID());
        report.setForumId(found.forum().getId());
        report.setPostId(postId);
        report.setReporterId(caller.userId());
        report.setReporterName(caller.name());
        report.setReason(reason);
        report.setStatus(ForumReport.Status.OPEN);
        report.setCreatedAt(clock.instant());
        reports.save(report);
        tellModerators(found, reason);
        return thanks;
    }

    private void tellModerators(Found found, String reason) {
        ForumThread thread = threads.findInTenant(found.post().getThreadId()).orElseThrow(ForumService::threadNotFound);
        Map<String, Object> vars = new HashMap<>();
        vars.put("course", found.forum().getCourseCode());
        vars.put("thread", thread.getTitle());
        vars.put("reason", reason);
        List<Notice> notices = new ArrayList<>();
        for (UUID moderator : access.moderatorsOf(found.forum())) {
            Recipient to = new Recipient(moderator, null, null, "/staff/forum/" + found.forum().getId() + "/reports");
            notices.add(new Notice(to, "forum.post_reported", vars));
        }
        notifier.send(notices);
    }

    /** The reported posts of a forum (FM-01): OPEN waiting for a decision, DONE decided. */
    public PageResponse<ReportedPost> reported(Caller caller, UUID forumId, String status, int page, int size) {
        Forum forum = forums.findInTenant(forumId).orElseThrow(ForumService::forumNotFound);
        forumService.requireModerator(caller, forum);
        ForumReport.Status wanted = ForumReport.Status.OPEN;
        if ("DONE".equalsIgnoreCase(status)) {
            wanted = ForumReport.Status.DONE;
        }
        List<Object[]> grouped = reports.reportedPosts(forumId, wanted);
        PageRequest request = TicketQueries.pageRequest(page, size);
        int from = Math.min(grouped.size(), (int) request.getOffset());
        int to = Math.min(grouped.size(), from + request.getPageSize());
        List<Object[]> pageRows = grouped.subList(from, to);
        List<UUID> postIds = new ArrayList<>();
        for (Object[] row : pageRows) {
            postIds.add((UUID) row[0]);
        }
        Map<UUID, ForumPost> postsById = new HashMap<>();
        Map<UUID, List<String>> reasons = new HashMap<>();
        Map<UUID, ForumThread> threadsById = new HashMap<>();
        if (!postIds.isEmpty()) {
            List<UUID> threadIds = new ArrayList<>();
            for (ForumPost post : posts.byIds(postIds)) {
                postsById.put(post.getId(), post);
                threadIds.add(post.getThreadId());
            }
            for (ForumReport report : reports.forPosts(postIds)) {
                reasons.computeIfAbsent(report.getPostId(), key -> new ArrayList<>()).add(report.getReason());
            }
            for (ForumThread thread : threads.byIds(threadIds)) {
                threadsById.put(thread.getId(), thread);
            }
        }
        List<ReportedPost> items = new ArrayList<>();
        for (Object[] row : pageRows) {
            ForumPost post = postsById.get((UUID) row[0]);
            ForumThread thread = threadsById.get(post.getThreadId());
            String outcome = "OPEN";
            if (row[3] != null) {
                outcome = (String) row[3];
            }
            items.add(new ReportedPost(
                    ForumService.postView(post, caller, true, false),
                    new ThreadRef(thread.getId(), thread.getTitle()),
                    (Long) row[1],
                    reasons.getOrDefault(post.getId(), List.of()),
                    (Instant) row[2],
                    outcome));
        }
        return new PageResponse<>(items, request.getPageNumber(), request.getPageSize(), grouped.size());
    }

    /** Hides a post (FM-02): students no longer see it (a hidden opening post hides its thread); the author gets a bell item. */
    public PostView hide(Caller caller, UUID postId, ReasonIn in) {
        String reason = TicketService.trimmed(in.reason());
        if (reason.isEmpty() || reason.length() > 300) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Say why the post is removed (up to 300 characters).",
                    Map.of("reason", "Say why (up to 300 characters)."));
        }
        Found found = find(postId);
        forumService.requireModerator(caller, found.forum());
        ForumPost post = transactions.execute(status -> {
            ForumPost hidden = posts.findInTenant(postId).orElseThrow(ModerationService::postNotFound);
            Instant now = clock.instant();
            hidden.setHidden(true);
            hidden.setHiddenReason(reason);
            hidden.setHiddenByName(caller.name());
            hidden.setHiddenAt(now);
            if (hidden.isOpening()) {
                threads.findInTenant(hidden.getThreadId()).ifPresent(thread -> thread.setHidden(true));
            }
            reports.close(postId, "HIDDEN", caller.name(), now);
            record(caller, found.forum(), hidden, "HIDDEN", reason, now);
            audit(caller, "FORUM_POST_HIDDEN", hidden, found.forum(), "post by " + hidden.getAuthorName() + " hidden: " + reason);
            return hidden;
        });
        ForumThread thread = threads.findInTenant(post.getThreadId()).orElseThrow(ForumService::threadNotFound);
        Map<String, Object> vars = new HashMap<>();
        vars.put("course", found.forum().getCourseCode());
        vars.put("thread", thread.getTitle());
        vars.put("reason", reason);
        Recipient author = new Recipient(post.getAuthorId(), null, post.getAuthorName(), "/forum/" + found.forum().getId() + "/rules");
        notifier.send(List.of(new Notice(author, "forum.post_hidden", vars)));
        return ForumService.postView(post, caller, true, false);
    }

    /** Puts a hidden post back. */
    public PostView restore(Caller caller, UUID postId) {
        Found found = find(postId);
        forumService.requireModerator(caller, found.forum());
        ForumPost post = transactions.execute(status -> {
            ForumPost shown = posts.findInTenant(postId).orElseThrow(ModerationService::postNotFound);
            Instant now = clock.instant();
            shown.setHidden(false);
            shown.setHiddenReason(null);
            shown.setHiddenByName(null);
            shown.setHiddenAt(null);
            if (shown.isOpening()) {
                threads.findInTenant(shown.getThreadId()).ifPresent(thread -> thread.setHidden(false));
            }
            record(caller, found.forum(), shown, "RESTORED", null, now);
            audit(caller, "FORUM_POST_RESTORED", shown, found.forum(), "post by " + shown.getAuthorName() + " restored");
            return shown;
        });
        return ForumService.postView(post, caller, true, false);
    }

    /** The reports were wrong: they close and the post stays. */
    public void dismiss(Caller caller, UUID postId) {
        Found found = find(postId);
        forumService.requireModerator(caller, found.forum());
        transactions.executeWithoutResult(status -> reports.close(postId, "DISMISSED", caller.name(), clock.instant()));
    }

    /** Warns the post's author (email and bell); open reports on the post close as WARNED. */
    public void warn(Caller caller, UUID postId, WarnIn in) {
        String message = TicketService.trimmed(in.message());
        if (message.length() < 5 || message.length() > 2000) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Write the warning (5 to 2,000 characters).",
                    Map.of("message", "Write the warning (5 to 2,000 characters)."));
        }
        Found found = find(postId);
        forumService.requireModerator(caller, found.forum());
        transactions.executeWithoutResult(status -> {
            Instant now = clock.instant();
            reports.close(postId, "WARNED", caller.name(), now);
            record(caller, found.forum(), found.post(), "WARNED", message, now);
            audit(caller, "FORUM_AUTHOR_WARNED", found.post(), found.forum(), found.post().getAuthorName() + " warned");
        });
        Map<String, Object> vars = new HashMap<>();
        vars.put("course", found.forum().getCourseCode());
        vars.put("sender", caller.name());
        vars.put("body", message);
        Recipient author = new Recipient(found.post().getAuthorId(), found.post().getAuthorEmail(), found.post().getAuthorName(),
                "/forum/" + found.forum().getId() + "/rules");
        notifier.send(List.of(new Notice(author, "forum.warning", vars)));
    }

    /** Forum conduct reports (FM-04): hides and warnings of the last 30 days, each with the author's count this month. */
    public PageResponse<ConductRow> conduct(Caller caller, int page, int size) {
        if (!caller.is(Role.ODEL_ADMIN) && !caller.readsOnly()) {
            throw ApiException.forbidden();
        }
        Instant now = clock.instant();
        Page<ModerationAction> found = actions.since(now.minus(Duration.ofDays(30)), TicketQueries.pageRequest(page, size));
        Set<UUID> authors = new HashSet<>();
        Set<UUID> postIds = new HashSet<>();
        for (ModerationAction action : found.getContent()) {
            authors.add(action.getAuthorId());
            postIds.add(action.getPostId());
        }
        Map<UUID, Long> thisMonth = new HashMap<>();
        Map<UUID, String> excerpts = new HashMap<>();
        if (!authors.isEmpty()) {
            Instant monthStart = LocalDate.now(Labels.LAGOS).withDayOfMonth(1).atStartOfDay(Labels.LAGOS).toInstant();
            for (Object[] row : actions.countsByAuthor(authors, monthStart)) {
                thisMonth.put((UUID) row[0], (Long) row[1]);
            }
            for (ForumPost post : posts.byIds(postIds)) {
                excerpts.put(post.getId(), TicketService.excerpt(post.getBody()));
            }
        }
        List<ConductRow> items = new ArrayList<>();
        for (ModerationAction action : found.getContent()) {
            items.add(new ConductRow(
                    new Author(action.getAuthorId(), action.getAuthorName(), "Student"),
                    action.getCourseCode(),
                    action.getPostId(),
                    excerpts.get(action.getPostId()),
                    action.getAction(),
                    action.getReason(),
                    action.getByName(),
                    action.getCreatedAt(),
                    Labels.at(action.getCreatedAt()),
                    thisMonth.getOrDefault(action.getAuthorId(), 0L)));
        }
        return new PageResponse<>(items, found.getNumber(), found.getSize(), found.getTotalElements());
    }

    // ------------------------------------------------------------------ steps

    private Found find(UUID postId) {
        ForumPost post = posts.findInTenant(postId).orElseThrow(ModerationService::postNotFound);
        Forum forum = forums.findInTenant(post.getForumId()).orElseThrow(ForumService::forumNotFound);
        return new Found(post, forum);
    }

    private void record(Caller caller, Forum forum, ForumPost post, String what, String reason, Instant now) {
        ModerationAction action = new ModerationAction();
        action.setId(UUID.randomUUID());
        action.setForumId(forum.getId());
        action.setCourseCode(forum.getCourseCode());
        action.setPostId(post.getId());
        action.setAuthorId(post.getAuthorId());
        action.setAuthorName(post.getAuthorName());
        action.setAction(what);
        action.setReason(reason);
        action.setByName(caller.name());
        action.setCreatedAt(now);
        actions.save(action);
    }

    private void audit(Caller caller, String action, ForumPost post, Forum forum, String summary) {
        audit.record(new AuditService.Entry(TenantContext.require(), caller.actor(), action, "FORUM_POST", post.getId(),
                forum.getCourseCode() + " forum: " + summary, null, null));
    }

    static ApiException postNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that post.");
    }
}
