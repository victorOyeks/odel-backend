package com.odel.support.service;

import com.odel.common.ApiException;
import com.odel.common.PageResponse;
import com.odel.common.audit.AuditService;
import com.odel.common.security.Role;
import com.odel.common.tenancy.TenantContext;
import com.odel.support.dto.HelpDtos.*;
import com.odel.support.entity.Article;
import com.odel.support.repository.ArticleRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.*;

/**
 * The help centre: published articles for students and staff (the university's own and the platform-wide ones), Postgres full-text
 * search, "was this helpful", and searches that found nothing. The ODeL admin edits the university's articles; the platform team
 * edits the platform-wide ones on the console; the director and management only read.
 */
@Service
public class HelpService {
    private final ArticleRepository articles;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public HelpService(ArticleRepository articles, AuditService audit, JdbcTemplate jdbc, Clock clock) {
        this.articles = articles;
        this.audit = audit;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ reading (anyone signed in)

    /** Published articles for the caller; with q, best match first (Postgres full-text search). record: count a search that found nothing. */
    @Transactional
    public SearchPage search(Caller caller, String q, String category, boolean record, int page, int size) {
        PageRequest request = TicketQueries.pageRequest(page, size);
        UUID[] tenants = readableTenants();
        String[] audiences = audiencesFor(caller);
        String categoryCode = "";
        Category chosen = Category.find(category);
        if (chosen != null) {
            categoryCode = chosen.name();
        }
        String words = TicketService.trimmed(q);
        List<ArticleRow> items;
        long total;
        if (words.isEmpty()) {
            items = jdbc.query("""
                    select id, tenant_id, title, left(body, 160) as summary, category, updated_at from articles
                    where tenant_id = any (?) and status = 'PUBLISHED' and audience = any (?) and (? = '' or category = ?)
                    order by updated_at desc limit ? offset ?""",
                    (row, index) -> row(row.getObject("id", UUID.class), row.getObject("tenant_id", UUID.class), row.getString("title"),
                            row.getString("summary"), row.getString("category"), row.getTimestamp("updated_at")),
                    tenants, audiences, categoryCode, categoryCode, request.getPageSize(), request.getOffset());
            total = count("""
                    select count(*) from articles where tenant_id = any (?) and status = 'PUBLISHED' and audience = any (?) and (? = '' or category = ?)""",
                    tenants, audiences, categoryCode, categoryCode);
        } else {
            items = jdbc.query("""
                    select id, tenant_id, title, left(body, 160) as summary, category, updated_at from articles
                    where tenant_id = any (?) and status = 'PUBLISHED' and audience = any (?) and (? = '' or category = ?)
                      and search_vector @@ websearch_to_tsquery('english', ?)
                    order by ts_rank(search_vector, websearch_to_tsquery('english', ?)) desc, updated_at desc limit ? offset ?""",
                    (row, index) -> row(row.getObject("id", UUID.class), row.getObject("tenant_id", UUID.class), row.getString("title"),
                            row.getString("summary"), row.getString("category"), row.getTimestamp("updated_at")),
                    tenants, audiences, categoryCode, categoryCode, words, words, request.getPageSize(), request.getOffset());
            total = count("""
                    select count(*) from articles where tenant_id = any (?) and status = 'PUBLISHED' and audience = any (?) and (? = '' or category = ?)
                      and search_vector @@ websearch_to_tsquery('english', ?)""",
                    tenants, audiences, categoryCode, categoryCode, words);
        }
        boolean noAnswer = !words.isEmpty() && total == 0;
        if (noAnswer && record && !caller.isProvider()) {
            countSearchWithNoAnswer(words);
        }
        return new SearchPage(items, request.getPageNumber(), request.getPageSize(), total, noAnswer);
    }

    /** One published article (or, for its editors, one in any state), with the helpful counts and the caller's own vote. */
    @Transactional(readOnly = true)
    public ArticleView article(Caller caller, UUID articleId) {
        Article article = readable(caller, articleId);
        return view(article, caller, null);
    }

    /** "Was this helpful?": one vote per person; voting again changes it. */
    @Transactional
    public VoteResult vote(Caller caller, UUID articleId, VoteIn in) {
        if (in.helpful() == null) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Say yes or no.", Map.of("helpful", "true or false."));
        }
        readable(caller, articleId);
        jdbc.update("""
                insert into article_votes (article_id, user_id, tenant_id, helpful, updated_at) values (?, ?, ?, ?, ?)
                on conflict (article_id, user_id) do update set helpful = excluded.helpful, updated_at = excluded.updated_at""",
                articleId, caller.userId(), TenantContext.require(), in.helpful(), Timestamp.from(clock.instant()));
        return new VoteResult(helpful(articleId), in.helpful(), "Thanks for telling us.");
    }

    // ------------------------------------------------------------------ editors (FQ-01, FQ-02)

    /** The editor's own articles in any state, with the helpful counts (one query for the page). */
    @Transactional(readOnly = true)
    public PageResponse<ArticleRow> manage(Caller caller, String status, String q, int page, int size) {
        requireReader(caller);
        String wanted = "";
        if (status != null && !status.isBlank()) {
            wanted = parseStatus(status).name();
        }
        Page<Article> found = articles.manage(wanted, TicketQueries.like(q), TicketQueries.pageRequest(page, size));
        Map<UUID, Helpful> counts = helpfulCounts(found.getContent());
        List<ArticleRow> items = new ArrayList<>();
        for (Article article : found.getContent()) {
            Helpful helpful = counts.getOrDefault(article.getId(), new Helpful(0, 0));
            items.add(new ArticleRow(
                    article.getId(),
                    article.getTitle(),
                    summary(article.getBody()),
                    article.getCategory(),
                    Category.labelOf(article.getCategory()),
                    scope(article.getTenantId()),
                    article.getStatus().name(),
                    article.getAudience().name(),
                    helpful,
                    article.getUpdatedByName(),
                    article.getUpdatedAt(),
                    Labels.at(article.getUpdatedAt())));
        }
        return new PageResponse<>(items, found.getNumber(), found.getSize(), found.getTotalElements());
    }

    /** A new article: a draft, or published at once. */
    @Transactional
    public ArticleView create(Caller caller, ArticleIn in) {
        requireEditor(caller);
        Article.Audience audience = checkArticle(in);
        Instant now = clock.instant();
        Article article = new Article();
        article.setId(UUID.randomUUID());
        fill(article, in, audience);
        article.setStatus(Article.Status.DRAFT);
        if (Boolean.TRUE.equals(in.publish())) {
            article.setStatus(Article.Status.PUBLISHED);
        }
        article.setCreatedByName(caller.name());
        article.setUpdatedByName(caller.name());
        article.setCreatedAt(now);
        article.setUpdatedAt(now);
        articles.save(article);
        audit(caller, article, "HELP_ARTICLE_CREATED", "Help article \"" + article.getTitle() + "\" written");
        String message = "Draft saved";
        if (article.getStatus() == Article.Status.PUBLISHED) {
            message = "Article published";
        }
        return view(article, caller, message);
    }

    @Transactional
    public ArticleView update(Caller caller, UUID articleId, ArticleIn in) {
        requireEditor(caller);
        Article article = own(articleId);
        Article.Audience audience = checkArticle(in);
        fill(article, in, audience);
        article.setUpdatedByName(caller.name());
        article.setUpdatedAt(clock.instant());
        audit(caller, article, "HELP_ARTICLE_CHANGED", "Help article \"" + article.getTitle() + "\" changed");
        return view(article, caller, "Article saved");
    }

    /** Publishes or unpublishes an article. */
    @Transactional
    public ArticleView setPublished(Caller caller, UUID articleId, boolean publish) {
        requireEditor(caller);
        Article article = own(articleId);
        Article.Status status = Article.Status.UNPUBLISHED;
        String action = "HELP_ARTICLE_UNPUBLISHED";
        String message = "Unpublished · students and staff no longer see it";
        if (publish) {
            status = Article.Status.PUBLISHED;
            action = "HELP_ARTICLE_PUBLISHED";
            message = "Published";
        }
        article.setStatus(status);
        article.setUpdatedByName(caller.name());
        article.setUpdatedAt(clock.instant());
        audit(caller, article, action, "Help article \"" + article.getTitle() + "\" " + status.name().toLowerCase(Locale.ROOT));
        return view(article, caller, message);
    }

    @Transactional
    public void delete(Caller caller, UUID articleId) {
        requireEditor(caller);
        Article article = own(articleId);
        audit(caller, article, "HELP_ARTICLE_DELETED", "Help article \"" + article.getTitle() + "\" deleted");
        articles.delete(article);
    }

    /** Searches that found nothing, most often first ("Searches with no answer" on FQ-01). */
    @Transactional(readOnly = true)
    public PageResponse<NoAnswer> noAnswer(Caller caller, int page, int size) {
        requireReader(caller);
        PageRequest request = TicketQueries.pageRequest(page, size);
        UUID tenantId = TenantContext.require();
        List<NoAnswer> items = jdbc.query("""
                select query, searches, last_at from help_searches where tenant_id = ? order by searches desc, last_at desc limit ? offset ?""",
                (row, index) -> new NoAnswer(row.getString("query"), row.getInt("searches"), row.getTimestamp("last_at").toInstant()),
                tenantId, request.getPageSize(), request.getOffset());
        long total = count("select count(*) from help_searches where tenant_id = ?", tenantId);
        return new PageResponse<>(items, request.getPageNumber(), request.getPageSize(), total);
    }

    // ------------------------------------------------------------------ steps

    /** The university's own articles and the platform-wide ones (on the console: the platform-wide ones only). */
    private static UUID[] readableTenants() {
        UUID current = TenantContext.require();
        if (current.equals(TenantContext.PLATFORM_TENANT_ID)) {
            return new UUID[]{current};
        }
        return new UUID[]{current, TenantContext.PLATFORM_TENANT_ID};
    }

    /** Students see articles for students; staff see articles for staff; both see "everyone". */
    static String[] audiencesFor(Caller caller) {
        if (caller.is(Role.STUDENT)) {
            return new String[]{"STUDENTS", "EVERYONE"};
        }
        if (caller.isProvider()) {
            return new String[]{"STUDENTS", "STAFF", "EVERYONE"};
        }
        return new String[]{"STAFF", "EVERYONE"};
    }

    /** An article the caller may read: published for her audience, or any state for the editors and readers of its own university. */
    private Article readable(Caller caller, UUID articleId) {
        List<Article> found = jdbc.query("""
                select id, tenant_id, title, body, category, audience, search_words, status, created_by_name, updated_by_name, created_at, updated_at
                from articles where id = ? and tenant_id = any (?)""",
                (row, index) -> articleFromRow(row), articleId, readableTenants());
        if (found.isEmpty()) {
            throw notFound();
        }
        Article article = found.get(0);
        boolean ownUniversity = article.getTenantId().equals(TenantContext.require());
        boolean editorSide = ownUniversity && (caller.is(Role.ODEL_ADMIN) || caller.readsOnly() || caller.isProvider());
        if (editorSide) {
            return article;
        }
        boolean published = article.getStatus() == Article.Status.PUBLISHED;
        boolean forCaller = Arrays.asList(audiencesFor(caller)).contains(article.getAudience().name());
        if (!published || !forCaller) {
            throw notFound();
        }
        return article;
    }

    private Article own(UUID articleId) {
        return articles.findInTenant(articleId).orElseThrow(HelpService::notFound);
    }

    private static void requireEditor(Caller caller) {
        if (caller.readsOnly()) {
            throw Callers.readOnly();
        }
        if (!caller.is(Role.ODEL_ADMIN) && !caller.isProvider()) {
            throw ApiException.forbidden();
        }
    }

    private static void requireReader(Caller caller) {
        if (!caller.is(Role.ODEL_ADMIN) && !caller.isProvider() && !caller.readsOnly()) {
            throw ApiException.forbidden();
        }
    }

    private static Article.Audience checkArticle(ArticleIn in) {
        Map<String, String> fields = new LinkedHashMap<>();
        String title = TicketService.trimmed(in.title());
        String body = TicketService.trimmed(in.body());
        if (title.length() < 3 || title.length() > 150) {
            fields.put("title", "Write a title of 3 to 150 characters.");
        }
        if (body.length() < 10 || body.length() > 20_000) {
            fields.put("body", "Write the article (10 to 20,000 characters).");
        }
        if (Category.find(in.category()) == null) {
            fields.put("category", "Choose what it is about.");
        }
        Article.Audience audience = parseAudience(in.audience());
        if (audience == null) {
            fields.put("audience", "Choose who sees it: STUDENTS, STAFF or EVERYONE.");
        }
        String words = TicketService.trimmed(in.searchWords());
        if (words.length() > 500) {
            fields.put("searchWords", "Keep the search words under 500 characters.");
        }
        if (!fields.isEmpty()) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", fields.values().iterator().next(), fields);
        }
        return audience;
    }

    private static void fill(Article article, ArticleIn in, Article.Audience audience) {
        article.setTitle(in.title().trim());
        article.setBody(in.body().trim());
        article.setCategory(Category.find(in.category()).name());
        article.setAudience(audience);
        article.setSearchWords(TicketService.blankToNull(in.searchWords()));
    }

    private static Article.Audience parseAudience(String audience) {
        if (audience == null) {
            return null;
        }
        try {
            return Article.Audience.valueOf(audience.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Article.Status parseStatus(String status) {
        try {
            return Article.Status.valueOf(status.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("invalid", "Use status DRAFT, PUBLISHED or UNPUBLISHED.");
        }
    }

    private void countSearchWithNoAnswer(String words) {
        String query = words.toLowerCase(Locale.ROOT);
        if (query.length() > 200) {
            query = query.substring(0, 200);
        }
        jdbc.update("""
                insert into help_searches (tenant_id, query, searches, last_at) values (?, ?, 1, ?)
                on conflict (tenant_id, query) do update set searches = help_searches.searches + 1, last_at = excluded.last_at""",
                TenantContext.require(), query, Timestamp.from(clock.instant()));
    }

    private ArticleView view(Article article, Caller caller, String message) {
        Boolean myVote = null;
        List<Boolean> votes = jdbc.queryForList("select helpful from article_votes where article_id = ? and user_id = ?",
                Boolean.class, article.getId(), caller.userId());
        if (!votes.isEmpty()) {
            myVote = votes.get(0);
        }
        return new ArticleView(
                article.getId(),
                article.getTitle(),
                article.getBody(),
                article.getCategory(),
                Category.labelOf(article.getCategory()),
                article.getAudience().name(),
                scope(article.getTenantId()),
                article.getStatus().name(),
                article.getSearchWords(),
                article.getUpdatedAt(),
                Labels.at(article.getUpdatedAt()),
                helpful(article.getId()),
                myVote,
                message);
    }

    private Helpful helpful(UUID articleId) {
        long[] counts = new long[2];
        jdbc.query("select helpful, count(*) as n from article_votes where article_id = ? group by helpful", row -> {
            if (row.getBoolean("helpful")) {
                counts[0] = row.getLong("n");
            } else {
                counts[1] = row.getLong("n");
            }
        }, articleId);
        return new Helpful(counts[0], counts[1]);
    }

    private Map<UUID, Helpful> helpfulCounts(List<Article> page) {
        Map<UUID, long[]> counts = new HashMap<>();
        if (page.isEmpty()) {
            return Map.of();
        }
        UUID[] ids = new UUID[page.size()];
        for (int i = 0; i < page.size(); i++) {
            ids[i] = page.get(i).getId();
        }
        jdbc.query("select article_id, helpful, count(*) as n from article_votes where article_id = any (?) group by article_id, helpful", row -> {
            long[] pair = counts.computeIfAbsent(row.getObject("article_id", UUID.class), key -> new long[2]);
            if (row.getBoolean("helpful")) {
                pair[0] = row.getLong("n");
            } else {
                pair[1] = row.getLong("n");
            }
        }, (Object) ids);
        Map<UUID, Helpful> out = new HashMap<>();
        for (Map.Entry<UUID, long[]> entry : counts.entrySet()) {
            out.put(entry.getKey(), new Helpful(entry.getValue()[0], entry.getValue()[1]));
        }
        return out;
    }

    private long count(String sql, Object... args) {
        Long total = jdbc.queryForObject(sql, Long.class, args);
        return total;
    }

    private void audit(Caller caller, Article article, String action, String summary) {
        audit.record(new AuditService.Entry(TenantContext.require(), caller.actor(), action, "HELP_ARTICLE", article.getId(), summary, null, null));
    }

    private static ArticleRow row(UUID id, UUID tenantId, String title, String summary, String category, Timestamp updated) {
        Instant updatedAt = updated.toInstant();
        return new ArticleRow(id, title, summary, category, Category.labelOf(category), scope(tenantId), null, null, null, null,
                updatedAt, Labels.at(updatedAt));
    }

    private static Article articleFromRow(java.sql.ResultSet row) throws java.sql.SQLException {
        Article article = new Article();
        article.setId(row.getObject("id", UUID.class));
        article.setTenantId(row.getObject("tenant_id", UUID.class));
        article.setTitle(row.getString("title"));
        article.setBody(row.getString("body"));
        article.setCategory(row.getString("category"));
        article.setAudience(Article.Audience.valueOf(row.getString("audience")));
        article.setSearchWords(row.getString("search_words"));
        article.setStatus(Article.Status.valueOf(row.getString("status")));
        article.setCreatedByName(row.getString("created_by_name"));
        article.setUpdatedByName(row.getString("updated_by_name"));
        article.setCreatedAt(row.getTimestamp("created_at").toInstant());
        article.setUpdatedAt(row.getTimestamp("updated_at").toInstant());
        return article;
    }

    static String scope(UUID tenantId) {
        if (TenantContext.PLATFORM_TENANT_ID.equals(tenantId)) {
            return "PLATFORM";
        }
        return "UNIVERSITY";
    }

    private static String summary(String body) {
        if (body.length() <= 160) {
            return body;
        }
        return body.substring(0, 160);
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that article.");
    }
}
