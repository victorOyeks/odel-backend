package com.odel.support.service;

import com.odel.common.ApiException;
import com.odel.common.PageResponse;
import com.odel.common.audit.AuditService;
import com.odel.common.security.Role;
import com.odel.common.tenancy.TenantContext;
import com.odel.support.client.PeerClient;
import com.odel.support.dto.ForumDtos.*;
import com.odel.support.dto.PeerDtos.CourseInfo;
import com.odel.support.dto.PeerDtos.RegCourse;
import com.odel.support.dto.PeerDtos.SemesterItem;
import com.odel.support.dto.PeerDtos.StudentCourses;
import com.odel.support.dto.PeerDtos.TaughtCourse;
import com.odel.support.dto.PeerDtos.Teaching;
import com.odel.support.entity.Forum;
import com.odel.support.entity.ForumFollow;
import com.odel.support.entity.ForumPost;
import com.odel.support.entity.ForumThread;
import com.odel.support.repository.*;
import com.odel.support.service.ForumAccess.ForumRole;
import com.odel.support.service.Notifier.Notice;
import com.odel.support.service.Notifier.Recipient;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.*;

/**
 * Course forums: one per course offering, made the first time anyone opens it. Threads (pinned first), replies, following a thread
 * (followers are told about replies), pinning and locking by the moderators. Hidden posts are never shown to students.
 */
@Service
public class ForumService {
    static final Set<String> FILTERS = Set.of("ALL", "UNANSWERED", "PINNED", "MINE", "REPORTED");

    private final ForumRepository forums;
    private final ForumThreadRepository threads;
    private final ForumPostRepository posts;
    private final ForumReportRepository reports;
    private final ForumFollowRepository follows;
    private final ForumAccess access;
    private final SemesterLookup semesters;
    private final PeerClient peers;
    private final Notifier notifier;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public ForumService(ForumRepository forums, ForumThreadRepository threads, ForumPostRepository posts, ForumReportRepository reports,
                        ForumFollowRepository follows, ForumAccess access, SemesterLookup semesters, PeerClient peers, Notifier notifier,
                        AuditService audit, JdbcTemplate jdbc, TransactionTemplate transactions, Clock clock) {
        this.forums = forums;
        this.threads = threads;
        this.posts = posts;
        this.reports = reports;
        this.follows = follows;
        this.access = access;
        this.semesters = semesters;
        this.peers = peers;
        this.notifier = notifier;
        this.audit = audit;
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.clock = clock;
    }

    /** A course in a semester, as a forum needs it. */
    record Offering(UUID courseId, String code, String title, SemesterItem semester) {}

    // ------------------------------------------------------------------ forums

    /**
     * The caller's forums (F-01, FM-00 "Switch course"): a student's registered courses this semester, the courses a lecturer or
     * facilitator teaches this session, or for the ODeL office, the director and management every forum opened this semester.
     */
    public PageResponse<ForumView> myForums(Caller caller, String q, int page, int size) {
        PageRequest request = TicketQueries.pageRequest(page, size);
        if (caller.is(Role.ODEL_ADMIN) || caller.readsOnly()) {
            SemesterItem current = semesters.current();
            Page<Forum> found = forums.inSemester(current.id(), TicketQueries.like(q), request);
            List<ForumView> items = views(found.getContent(), caller);
            return new PageResponse<>(items, found.getNumber(), found.getSize(), found.getTotalElements());
        }
        List<Offering> offerings = offeringsOf(caller);
        List<Offering> matching = new ArrayList<>();
        String search = TicketService.trimmed(q).toLowerCase(Locale.ROOT);
        for (Offering offering : offerings) {
            boolean matches = search.isEmpty() || offering.code().toLowerCase(Locale.ROOT).contains(search)
                    || offering.title().toLowerCase(Locale.ROOT).contains(search);
            if (matches) {
                matching.add(offering);
            }
        }
        List<Forum> opened = openAll(matching);
        int from = Math.min(opened.size(), (int) request.getOffset());
        int to = Math.min(opened.size(), from + request.getPageSize());
        List<ForumView> items = views(opened.subList(from, to), caller);
        return new PageResponse<>(items, request.getPageNumber(), request.getPageSize(), opened.size());
    }

    /** A course's forum (made if needed); semesterId defaults to the semester of this session the course runs in. */
    public ForumView openForCourse(Caller caller, UUID courseId, UUID semesterId) {
        CourseInfo course = peers.course(courseId).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that course."));
        SemesterItem semester;
        if (semesterId != null) {
            semester = semesters.byId(semesterId);
        } else {
            semester = semesters.forCourse(course.semester());
        }
        Forum forum = openAll(List.of(new Offering(course.id(), course.code(), course.title(), semester))).get(0);
        access.roleIn(caller, forum);
        return views(List.of(forum), caller).get(0);
    }

    public ForumView forum(Caller caller, UUID forumId) {
        Forum forum = forumFor(caller, forumId);
        return views(List.of(forum), caller).get(0);
    }

    /** The forum, if the caller has a place in it (else 403; another university's → 404). */
    public Forum forumFor(Caller caller, UUID forumId) {
        Forum forum = forums.findInTenant(forumId).orElseThrow(ForumService::forumNotFound);
        access.roleIn(caller, forum);
        return forum;
    }

    private List<Offering> offeringsOf(Caller caller) {
        List<Offering> offerings = new ArrayList<>();
        if (caller.is(Role.STUDENT)) {
            SemesterItem current = semesters.current();
            StudentCourses registration = peers.studentCourses(caller.student().id(), current.id());
            if (registration != null && registration.courses() != null) {
                for (RegCourse course : registration.courses()) {
                    offerings.add(new Offering(course.courseId(), course.code(), course.title(), current));
                }
            }
            return offerings;
        }
        if (caller.is(Role.LECTURER) || caller.is(Role.FACILITATOR)) {
            SemesterItem current = semesters.current();
            Teaching teaching = peers.teaching(current.sessionId());
            if (teaching == null || teaching.items() == null) {
                return offerings;
            }
            for (TaughtCourse taught : teaching.items()) {
                if (ForumAccess.teaches(caller.userId(), taught)) {
                    SemesterItem semester = semesters.forCourse(taught.course().semester());
                    offerings.add(new Offering(taught.course().id(), taught.course().code(), taught.course().title(), semester));
                }
            }
            return offerings;
        }
        throw ApiException.forbidden();
    }

    /** The forums of these offerings, making the missing ones (insert-if-absent, then one read per semester). */
    private List<Forum> openAll(List<Offering> offerings) {
        if (offerings.isEmpty()) {
            return List.of();
        }
        UUID tenantId = TenantContext.require();
        Instant now = clock.instant();
        List<Object[]> rows = new ArrayList<>();
        Map<UUID, List<UUID>> coursesBySemester = new LinkedHashMap<>();
        for (Offering offering : offerings) {
            rows.add(new Object[]{UUID.randomUUID(), tenantId, offering.courseId(), offering.semester().id(), offering.code(), offering.title(),
                    SemesterLookup.label(offering.semester()), Timestamp.from(now)});
            coursesBySemester.computeIfAbsent(offering.semester().id(), key -> new ArrayList<>()).add(offering.courseId());
        }
        jdbc.batchUpdate("""
                insert into forums (id, tenant_id, course_id, semester_id, course_code, course_title, semester_label, created_at)
                values (?, ?, ?, ?, ?, ?, ?, ?) on conflict (tenant_id, course_id, semester_id) do nothing""", rows);
        List<Forum> found = new ArrayList<>();
        for (Map.Entry<UUID, List<UUID>> semester : coursesBySemester.entrySet()) {
            found.addAll(forums.forCourses(semester.getKey(), semester.getValue()));
        }
        found.sort(Comparator.comparing(Forum::getCourseCode));
        return found;
    }

    /** Forum cards with their counts (two grouped queries for the whole list). */
    private List<ForumView> views(List<Forum> list, Caller caller) {
        List<UUID> ids = new ArrayList<>();
        for (Forum forum : list) {
            ids.add(forum.getId());
        }
        Map<UUID, long[]> threadCounts = new HashMap<>();
        Map<UUID, Long> reportCounts = new HashMap<>();
        if (!ids.isEmpty()) {
            for (Object[] row : threads.counts(ids)) {
                threadCounts.put((UUID) row[0], new long[]{(Long) row[1], (Long) row[2], (Long) row[3]});
            }
            for (Object[] row : reports.openCounts(ids)) {
                reportCounts.put((UUID) row[0], (Long) row[1]);
            }
        }
        boolean staffSide = caller.is(Role.ODEL_ADMIN) || caller.readsOnly() || caller.is(Role.LECTURER) || caller.is(Role.FACILITATOR);
        List<ForumView> out = new ArrayList<>();
        for (Forum forum : list) {
            long[] counts = threadCounts.getOrDefault(forum.getId(), new long[3]);
            Long reported = null;
            if (staffSide) {
                reported = reportCounts.getOrDefault(forum.getId(), 0L);
            }
            String myRole = myRole(caller);
            out.add(new ForumView(
                    forum.getId(),
                    new CourseView(forum.getCourseId(), forum.getCourseCode(), forum.getCourseTitle()),
                    new SemesterView(forum.getSemesterId(), forum.getSemesterLabel()),
                    myRole,
                    new ForumCounts(counts[0], counts[1], reported, counts[2])));
        }
        return out;
    }

    /** The role a list shows (the access check itself is ForumAccess.roleIn). */
    private static String myRole(Caller caller) {
        if (caller.is(Role.STUDENT)) {
            return ForumRole.MEMBER.name();
        }
        if (caller.readsOnly()) {
            return ForumRole.READER.name();
        }
        return ForumRole.MODERATOR.name();
    }

    // ------------------------------------------------------------------ threads

    /** A forum's threads, pinned first (F-01, FM-00). */
    public PageResponse<ThreadView> threads(Caller caller, UUID forumId, String filter, String q, int page, int size) {
        Forum forum = forums.findInTenant(forumId).orElseThrow(ForumService::forumNotFound);
        ForumRole role = access.roleIn(caller, forum);
        String chosen = "ALL";
        if (filter != null && FILTERS.contains(filter.trim().toUpperCase(Locale.ROOT))) {
            chosen = filter.trim().toUpperCase(Locale.ROOT);
        }
        boolean moderator = role == ForumRole.MODERATOR;
        if (chosen.equals("REPORTED") && !moderator) {
            throw new ApiException(HttpStatus.FORBIDDEN, "not_moderator", "Only the course's lecturer and facilitators see reported posts.");
        }
        Page<ForumThread> found = threads.list(forumId, moderator, chosen, caller.userId(), TicketQueries.like(q), TicketQueries.pageRequest(page, size));
        List<ThreadView> items = new ArrayList<>();
        for (ForumThread thread : found.getContent()) {
            items.add(threadView(thread, moderator, null));
        }
        return new PageResponse<>(items, found.getNumber(), found.getSize(), found.getTotalElements());
    }

    /** Starts a thread (F-03, FM-00b); only moderators pin or lock it. The author follows it. */
    public ThreadView newThread(Caller caller, UUID forumId, ThreadIn in) {
        Map<String, String> fields = new LinkedHashMap<>();
        String title = TicketService.trimmed(in.title());
        String body = TicketService.trimmed(in.body());
        if (title.length() < 5 || title.length() > 200) {
            fields.put("title", "Write a title of 5 to 200 characters.");
        }
        if (body.isEmpty() || body.length() > 10_000) {
            fields.put("body", "Write your post (up to 10,000 characters).");
        }
        if (in.week() != null && (in.week() < 1 || in.week() > 30)) {
            fields.put("week", "Choose a week from 1 to 30, or none.");
        }
        if (!fields.isEmpty()) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", fields.values().iterator().next(), fields);
        }
        Forum forum = forums.findInTenant(forumId).orElseThrow(ForumService::forumNotFound);
        ForumRole role = access.roleIn(caller, forum);
        if (role == ForumRole.READER) {
            throw ForumAccess.readOnly();
        }
        boolean moderator = role == ForumRole.MODERATOR;
        if (!moderator && (Boolean.TRUE.equals(in.pinned()) || Boolean.TRUE.equals(in.locked()))) {
            throw new ApiException(HttpStatus.FORBIDDEN, "not_moderator", "Only the course's lecturer and facilitators pin or lock threads.");
        }
        return transactions.execute(status -> {
            Instant now = clock.instant();
            ForumThread thread = new ForumThread();
            thread.setId(UUID.randomUUID());
            thread.setForumId(forumId);
            thread.setTitle(title);
            thread.setAuthorId(caller.userId());
            thread.setAuthorName(caller.name());
            thread.setAuthorRole(ForumAccess.authorRole(caller));
            thread.setWeek(in.week());
            thread.setPinned(Boolean.TRUE.equals(in.pinned()));
            thread.setLocked(Boolean.TRUE.equals(in.locked()));
            thread.setLastPostAt(now);
            thread.setCreatedAt(now);
            threads.save(thread);
            posts.save(post(thread, caller, body, true, now));
            follows.save(follow(thread, caller, now));
            return threadView(thread, moderator, true);
        });
    }

    /** A thread with a page of its posts (F-02, FM-03). Students never see hidden posts; a hidden opening post hides the thread. */
    public ThreadPage thread(Caller caller, UUID threadId, int page, int size) {
        ForumThread thread = threads.findInTenant(threadId).orElseThrow(ForumService::threadNotFound);
        Forum forum = forums.findInTenant(thread.getForumId()).orElseThrow(ForumService::forumNotFound);
        ForumRole role = access.roleIn(caller, forum);
        boolean moderator = role == ForumRole.MODERATOR;
        if (thread.isHidden() && !moderator) {
            throw threadNotFound();
        }
        Page<ForumPost> found = posts.inThread(threadId, moderator, TicketQueries.pageRequest(page, size));
        List<UUID> postIds = new ArrayList<>();
        for (ForumPost post : found.getContent()) {
            postIds.add(post.getId());
        }
        Set<UUID> reportedByMe = new HashSet<>();
        if (!postIds.isEmpty()) {
            reportedByMe.addAll(reports.reportedBy(caller.userId(), postIds));
        }
        List<PostView> items = new ArrayList<>();
        for (ForumPost post : found.getContent()) {
            items.add(postView(post, caller, moderator, reportedByMe.contains(post.getId())));
        }
        boolean following = follows.find(threadId, caller.userId()).isPresent();
        return new ThreadPage(threadView(thread, moderator, following), items, found.getNumber(), found.getSize(), found.getTotalElements());
    }

    /** Replies in a thread; the followers (not the writer) are told (forum.reply). A locked thread takes no more replies from students. */
    public PostView reply(Caller caller, UUID threadId, PostIn in) {
        String body = TicketService.trimmed(in.body());
        if (body.isEmpty() || body.length() > 10_000) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Write your reply (up to 10,000 characters).",
                    Map.of("body", "Write your reply (up to 10,000 characters)."));
        }
        ForumThread found = threads.findInTenant(threadId).orElseThrow(ForumService::threadNotFound);
        Forum forum = forums.findInTenant(found.getForumId()).orElseThrow(ForumService::forumNotFound);
        ForumRole role = access.roleIn(caller, forum);
        if (role == ForumRole.READER) {
            throw ForumAccess.readOnly();
        }
        boolean moderator = role == ForumRole.MODERATOR;
        if (found.isHidden() && !moderator) {
            throw threadNotFound();
        }
        Replied replied = transactions.execute(status -> {
            ForumThread thread = threads.findInTenant(threadId).orElseThrow(ForumService::threadNotFound);
            if (thread.isLocked() && !moderator) {
                throw new ApiException(HttpStatus.CONFLICT, "thread_locked", "This thread is locked. Start a new thread to ask something else.");
            }
            Instant now = clock.instant();
            ForumPost post = posts.save(post(thread, caller, body, false, now));
            thread.setReplyCount(thread.getReplyCount() + 1);
            thread.setLastPostAt(now);
            List<ForumFollow> followers = follows.forThread(threadId);
            return new Replied(postView(post, caller, moderator, false), thread, followers);
        });
        tellFollowers(forum, replied.thread(), replied.followers(), caller, body);
        return replied.view();
    }

    /** What a reply's transaction hands back: the new post, the thread, and who to tell. */
    record Replied(PostView view, ForumThread thread, List<ForumFollow> followers) {}

    private void tellFollowers(Forum forum, ForumThread thread, List<ForumFollow> followers, Caller writer, String body) {
        List<Notice> notices = new ArrayList<>();
        for (ForumFollow follower : followers) {
            if (follower.getUserId().equals(writer.userId())) {
                continue;
            }
            Map<String, Object> vars = new HashMap<>();
            vars.put("course", forum.getCourseCode());
            vars.put("thread", thread.getTitle());
            vars.put("author", writer.name());
            vars.put("body", TicketService.excerpt(body));
            Recipient to = new Recipient(follower.getUserId(), follower.getEmail(), follower.getName(), "/forum/threads/" + thread.getId());
            notices.add(new Notice(to, "forum.reply", vars));
        }
        notifier.send(notices);
    }

    /** Follow a thread: told about new replies. */
    public FollowView follow(Caller caller, UUID threadId) {
        ForumThread thread = visibleThread(caller, threadId);
        if (follows.find(threadId, caller.userId()).isEmpty()) {
            follows.save(follow(thread, caller, clock.instant()));
        }
        return new FollowView(true, "Following · we will tell you about new replies");
    }

    public FollowView unfollow(Caller caller, UUID threadId) {
        visibleThread(caller, threadId);
        follows.find(threadId, caller.userId()).ifPresent(follows::delete);
        return new FollowView(false, "Not following");
    }

    /** Pins or locks a thread (moderators). */
    public ThreadView settings(Caller caller, UUID threadId, ThreadSettingsIn in) {
        ForumThread found = threads.findInTenant(threadId).orElseThrow(ForumService::threadNotFound);
        Forum forum = forums.findInTenant(found.getForumId()).orElseThrow(ForumService::forumNotFound);
        requireModerator(caller, forum);
        return transactions.execute(status -> {
            ForumThread thread = threads.findInTenant(threadId).orElseThrow(ForumService::threadNotFound);
            if (in.pinned() != null && in.pinned() != thread.isPinned()) {
                thread.setPinned(in.pinned());
                moderationAudit(caller, "FORUM_THREAD_PINNED", thread, forum, pinnedSummary(thread));
            }
            if (in.locked() != null && in.locked() != thread.isLocked()) {
                thread.setLocked(in.locked());
                moderationAudit(caller, "FORUM_THREAD_LOCKED", thread, forum, lockedSummary(thread));
            }
            return threadView(thread, true, null);
        });
    }

    // ------------------------------------------------------------------ helpers shared with moderation

    /** Throws unless the caller moderates this forum. */
    public ForumRole requireModerator(Caller caller, Forum forum) {
        ForumRole role = access.roleIn(caller, forum);
        if (role == ForumRole.READER) {
            throw ForumAccess.readOnly();
        }
        if (role != ForumRole.MODERATOR) {
            throw new ApiException(HttpStatus.FORBIDDEN, "forbidden", "Only the course's lecturer and facilitators moderate the forum.");
        }
        return role;
    }

    private ForumThread visibleThread(Caller caller, UUID threadId) {
        ForumThread thread = threads.findInTenant(threadId).orElseThrow(ForumService::threadNotFound);
        Forum forum = forums.findInTenant(thread.getForumId()).orElseThrow(ForumService::forumNotFound);
        ForumRole role = access.roleIn(caller, forum);
        if (thread.isHidden() && role != ForumRole.MODERATOR) {
            throw threadNotFound();
        }
        return thread;
    }

    private ForumPost post(ForumThread thread, Caller caller, String body, boolean opening, Instant now) {
        ForumPost post = new ForumPost();
        post.setId(UUID.randomUUID());
        post.setForumId(thread.getForumId());
        post.setThreadId(thread.getId());
        post.setOpening(opening);
        post.setBody(body);
        post.setAuthorId(caller.userId());
        post.setAuthorName(caller.name());
        post.setAuthorRole(ForumAccess.authorRole(caller));
        post.setAuthorEmail(caller.email());
        post.setCreatedAt(now);
        return post;
    }

    private static ForumFollow follow(ForumThread thread, Caller caller, Instant now) {
        ForumFollow follow = new ForumFollow();
        follow.setId(UUID.randomUUID());
        follow.setThreadId(thread.getId());
        follow.setUserId(caller.userId());
        follow.setName(caller.name());
        follow.setEmail(caller.email());
        follow.setCreatedAt(now);
        return follow;
    }

    static ThreadView threadView(ForumThread thread, boolean moderator, Boolean following) {
        Boolean hidden = null;
        if (moderator) {
            hidden = thread.isHidden();
        }
        Instant lastReplyAt = null;
        if (thread.getReplyCount() > 0) {
            lastReplyAt = thread.getLastPostAt();
        }
        return new ThreadView(
                thread.getId(),
                thread.getForumId(),
                thread.getTitle(),
                new Author(thread.getAuthorId(), thread.getAuthorName(), thread.getAuthorRole()),
                thread.getWeek(),
                thread.getReplyCount(),
                thread.isPinned(),
                thread.isLocked(),
                hidden,
                following,
                lastReplyAt,
                Labels.at(lastReplyAt),
                thread.getCreatedAt());
    }

    static PostView postView(ForumPost post, Caller caller, boolean moderator, boolean reportedByMe) {
        Boolean hidden = null;
        String hiddenReason = null;
        if (moderator) {
            hidden = post.isHidden();
            hiddenReason = post.getHiddenReason();
        }
        return new PostView(
                post.getId(),
                post.getBody(),
                new Author(post.getAuthorId(), post.getAuthorName(), post.getAuthorRole()),
                caller.userId().equals(post.getAuthorId()),
                post.isOpening(),
                hidden,
                hiddenReason,
                reportedByMe,
                post.getCreatedAt(),
                Labels.at(post.getCreatedAt()));
    }

    private void moderationAudit(Caller caller, String action, ForumThread thread, Forum forum, String summary) {
        audit.record(new AuditService.Entry(TenantContext.require(), caller.actor(), action, "FORUM_THREAD", thread.getId(),
                forum.getCourseCode() + " forum: " + summary, null, null));
    }

    private static String pinnedSummary(ForumThread thread) {
        if (thread.isPinned()) {
            return "\"" + thread.getTitle() + "\" pinned";
        }
        return "\"" + thread.getTitle() + "\" unpinned";
    }

    private static String lockedSummary(ForumThread thread) {
        if (thread.isLocked()) {
            return "\"" + thread.getTitle() + "\" locked";
        }
        return "\"" + thread.getTitle() + "\" unlocked";
    }

    static ApiException forumNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that forum.");
    }

    static ApiException threadNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that thread. It may have been removed.");
    }
}
