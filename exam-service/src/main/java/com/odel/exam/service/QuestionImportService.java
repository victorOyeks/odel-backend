package com.odel.exam.service;

import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.files.StorageService;
import com.odel.common.files.StoredFiles;
import com.odel.common.security.CurrentUser;
import com.odel.common.tenancy.TenantContext;
import com.odel.exam.dto.BankDtos.*;
import com.odel.exam.entity.Bank;
import com.odel.exam.entity.BankTopic;
import com.odel.exam.entity.Question;
import com.odel.exam.entity.QuestionImport;
import com.odel.exam.repository.BankRepository;
import com.odel.exam.repository.BankTopicRepository;
import com.odel.exam.repository.QuestionImportRepository;
import com.odel.exam.repository.QuestionRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/** XO-04 / XO-04c: the browser puts the file in storage; the check reports row by row; rows are fixed or skipped; confirm adds the ready ones. */
@Service
public class QuestionImportService {
    static final long MAX_BYTES = 5L * 1024 * 1024;
    static final Duration VALID_FOR = Duration.ofHours(24);
    static final TypeReference<List<ImportRows.Row>> ROWS = new TypeReference<>() {};

    private final BankService bankService;
    private final BankRepository banks;
    private final BankTopicRepository topics;
    private final QuestionRepository questions;
    private final QuestionImportRepository imports;
    private final StorageService storage;
    private final StoredFiles files;
    private final AccessService access;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final Clock clock;

    public QuestionImportService(BankService bankService, BankRepository banks, BankTopicRepository topics, QuestionRepository questions,
                                 QuestionImportRepository imports, StorageService storage, StoredFiles files, AccessService access, AuditService audit,
                                 TransactionTemplate tx, Clock clock) {
        this.bankService = bankService;
        this.banks = banks;
        this.topics = topics;
        this.questions = questions;
        this.imports = imports;
        this.storage = storage;
        this.files = files;
        this.access = access;
        this.audit = audit;
        this.tx = tx;
        this.clock = clock;
    }

    public static String template() {
        return ImportRows.TEMPLATE_HEADER + "\r\n"
                + "single,Linked lists,easy,1,Which statement about a singly linked list is true?,Each node points to the next node,Each node points to the previous node,"
                + "Nodes are stored next to each other in memory,It can only hold numbers,,,A,\r\n"
                + "theory,Stacks and queues,hard,15,Explain how a stack checks that brackets are balanced.,,,,,,,,"
                + "\"Push opening brackets (3); Check the top matches on closing (4); Empty stack at the end (3); Worked example (2); Complexity stated (3)\"\r\n";
    }

    public static UploadLink link(StorageService storage, Clock clock, String prefix, UploadIn in, Set<String> extensions, long maxBytes, String kinds) {
        Map<String, String> f = new LinkedHashMap<>();
        String name = in == null || in.fileName() == null ? "" : in.fileName().trim();
        String lower = name.toLowerCase(Locale.ROOT);
        String ext = lower.contains(".") ? lower.substring(lower.lastIndexOf('.') + 1) : "";
        if (name.isEmpty()) f.put("fileName", "Choose a file.");
        else if (ext.equals("xls")) f.put("fileName", "Save the file as .xlsx or CSV and upload that.");
        else if (!extensions.contains(ext)) f.put("fileName", "Upload " + kinds + ".");
        if (in != null && in.size() != null && in.size() > maxBytes) f.put("size", "The file is over " + (maxBytes / 1024 / 1024) + " MB.");
        if (!f.isEmpty()) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", f.values().iterator().next(), f);
        String key = prefix + "/" + UUID.randomUUID() + "." + ext;
        Duration ttl = Duration.ofMinutes(15);
        String type = switch (ext) {
            case "csv" -> "text/csv";
            case "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            case "pdf" -> "application/pdf";
            default -> "application/octet-stream";
        };
        return new UploadLink(key, storage.presignPut(key, ttl), "PUT", Map.of("Content-Type", type), clock.instant().plus(ttl));
    }

    static String prefix(UUID bankId) {
        return "exam/" + TenantContext.require() + "/banks/" + bankId + "/imports";
    }

    public UploadLink uploadLink(CurrentUser cu, UUID bankId, UploadIn in) {
        BankService.Ctx c = bankService.ctx(cu, bankId);
        access.contribute(cu, c.course());
        BankService.requireOpen(c.bank());
        return link(storage, clock, prefix(bankId), in, Set.of("csv", "xlsx"), MAX_BYTES, "a .csv or .xlsx file");
    }

    ImportRows.BankView bankView(UUID bankId) {
        Map<String, UUID> byLower = new HashMap<>();
        List<String> names = new ArrayList<>();
        for (BankTopic t : topics.forBank(bankId)) {
            byLower.put(t.getName().toLowerCase(Locale.ROOT), t.getId());
            names.add(t.getName());
        }
        Map<String, Integer> existing = new HashMap<>();
        for (Question q : questions.forBank(bankId)) if (q.getStatus() != Question.Status.RETIRED) existing.putIfAbsent(q.getNormText(), q.getNumber());
        return new ImportRows.BankView(byLower, names, existing);
    }

    public ImportView check(CurrentUser cu, UUID bankId, ImportIn in) {
        BankService.Ctx c = bankService.ctx(cu, bankId);
        access.contribute(cu, c.course());
        BankService.requireOpen(c.bank());
        String key = in == null || in.key() == null ? "" : in.key().trim();
        if (!key.startsWith(prefix(bankId) + "/") || key.contains("..")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "upload_missing", "We could not find the uploaded file. Upload it again.");
        }
        String fileName = in.fileName() == null || in.fileName().isBlank() ? key.substring(key.lastIndexOf('/') + 1) : in.fileName().trim();
        byte[] bytes = files.read(key, MAX_BYTES);
        List<ImportRows.Row> raw = ImportRows.rows(SheetReader.read(fileName, bytes));
        List<ImportRows.Row> rows = ImportRows.checkAll(raw, bankView(bankId)).stream().map(ImportRows.Checked::row).toList();
        QuestionImport imp = new QuestionImport();
        imp.setId(UUID.randomUUID());
        imp.setBankId(bankId);
        imp.setFileName(fileName.length() > 300 ? fileName.substring(0, 300) : fileName);
        imp.setFileKey(key);
        imp.setStatus(QuestionImport.Status.CHECKED);
        imp.setRows(JsonText.write(rows));
        imp.setCheckedAt(clock.instant());
        imp.setCheckedByName(access.actor(cu).name());
        imports.save(imp);
        return view(imp, rows, null, null);
    }

    QuestionImport find(UUID bankId, UUID importId) {
        QuestionImport imp = imports.findInTenant(importId).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that import."));
        if (!imp.getBankId().equals(bankId)) throw new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that import.");
        return imp;
    }

    public ImportView get(CurrentUser cu, UUID bankId, UUID importId, String status) {
        BankService.Ctx c = bankService.ctx(cu, bankId);
        access.contribute(cu, c.course());
        QuestionImport imp = find(bankId, importId);
        return view(imp, JsonText.read(imp.getRows(), ROWS, List.of()), status, null);
    }

    static ImportView view(QuestionImport imp, List<ImportRows.Row> rows, String status, String message) {
        int ready = 0, fix = 0, skipped = 0;
        for (ImportRows.Row r : rows) {
            switch (r.status()) {
                case "READY" -> ready++;
                case "NEEDS_FIXING" -> fix++;
                case "SKIPPED" -> skipped++;
                default -> { }
            }
        }
        String st = status == null || status.isBlank() ? null : status.trim().toUpperCase(Locale.ROOT);
        List<ImportRows.Row> shown = st == null ? rows : rows.stream().filter(r -> st.equals(r.status())).toList();
        String msg = message != null ? message : imp.getStatus() == QuestionImport.Status.ADDED
                ? imp.getAdded() + " questions added"
                : ready + " ready to add" + (fix > 0 ? " · " + fix + " need fixing" : "") + (skipped > 0 ? " · " + skipped + " skipped" : "");
        return new ImportView(imp.getId(), imp.getFileName(), imp.getStatus().name(), rows.size(), ready, fix, skipped, imp.getAdded(), shown,
                imp.getCheckedAt(), imp.getCheckedByName(), msg);
    }

    QuestionImport editable(CurrentUser cu, UUID bankId, UUID importId) {
        BankService.Ctx c = bankService.ctx(cu, bankId);
        access.contribute(cu, c.course());
        BankService.requireOpen(c.bank());
        QuestionImport imp = find(bankId, importId);
        if (imp.getStatus() == QuestionImport.Status.ADDED) throw new ApiException(HttpStatus.CONFLICT, "already_added", "These questions have already been added.");
        if (imp.getCheckedAt().plus(VALID_FOR).isBefore(clock.instant())) throw new ApiException(HttpStatus.GONE, "expired", "This check is more than a day old. Check the file again.");
        return imp;
    }

    public ImportView fixRow(CurrentUser cu, UUID bankId, UUID importId, int rowNumber, RowIn in) {
        QuestionImport imp = editable(cu, bankId, importId);
        List<ImportRows.Row> rows = new ArrayList<>(JsonText.read(imp.getRows(), ROWS, List.of()));
        int i = indexOf(rows, rowNumber);
        ImportRows.Row old = rows.get(i);
        rows.set(i, new ImportRows.Row(old.row(), null, in.type(), in.topic(), in.difficulty(), in.marks(), in.text(),
                in.options() == null ? List.of() : in.options(), in.answer(), in.markingGuide(), List.of()));
        rows = ImportRows.checkAll(rows, bankView(bankId)).stream().map(ImportRows.Checked::row).toList();
        imp.setRows(JsonText.write(rows));
        imports.save(imp);
        ImportRows.Row now = rows.get(i);
        return view(imp, rows, null, "READY".equals(now.status()) ? "Row " + rowNumber + " is ready" : "Row " + rowNumber + " still needs fixing");
    }

    public ImportView skipRow(CurrentUser cu, UUID bankId, UUID importId, int rowNumber) {
        QuestionImport imp = editable(cu, bankId, importId);
        List<ImportRows.Row> rows = new ArrayList<>(JsonText.read(imp.getRows(), ROWS, List.of()));
        int i = indexOf(rows, rowNumber);
        rows.set(i, rows.get(i).withStatus("SKIPPED", rows.get(i).problems()));
        imp.setRows(JsonText.write(rows));
        imports.save(imp);
        return view(imp, rows, null, "Row " + rowNumber + " skipped");
    }

    static int indexOf(List<ImportRows.Row> rows, int rowNumber) {
        for (int i = 0; i < rows.size(); i++) if (rows.get(i).row() == rowNumber) return i;
        throw new ApiException(HttpStatus.NOT_FOUND, "not_found", "Row " + rowNumber + " is not in this file.");
    }

    public ImportView confirm(CurrentUser cu, UUID bankId, UUID importId) {
        QuestionImport imp = editable(cu, bankId, importId);
        List<ImportRows.Checked> checked = ImportRows.checkAll(JsonText.read(imp.getRows(), ROWS, List.of()), bankView(bankId));
        AuditService.Actor actor = access.actor(cu);
        List<ImportRows.Row> after = new ArrayList<>();
        int added = Objects.requireNonNull(tx.execute(s -> {
            Bank b = banks.findInTenant(bankId).orElseThrow();
            BankService.requireOpen(b);
            int n = 0;
            for (ImportRows.Checked c : checked) {
                if (c.draft() != null && "READY".equals(c.row().status())) {
                    bankService.add(b, c.draft(), null, cu.userId(), actor.name());
                    after.add(c.row().withStatus("ADDED", List.of()));
                    n++;
                } else if ("NEEDS_FIXING".equals(c.row().status())) {
                    after.add(c.row().withStatus("SKIPPED", c.row().problems()));
                } else {
                    after.add(c.row());
                }
            }
            bankService.touch(b, actor.name());
            banks.save(b);
            imp.setStatus(QuestionImport.Status.ADDED);
            imp.setAdded(n);
            imp.setAddedAt(clock.instant());
            imp.setRows(JsonText.write(after));
            imports.save(imp);
            long skipped = after.stream().filter(r -> "SKIPPED".equals(r.status())).count();
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "EXAM_QUESTIONS_IMPORTED", "bank", bankId,
                    "Imported " + imp.getFileName() + " into the " + b.getCourseCode() + " bank: " + n + " added, " + skipped + " skipped", null,
                    Map.of("added", n, "skipped", skipped, "fileName", imp.getFileName())));
            return n;
        }));
        boolean review = banks.findInTenant(bankId).map(Bank::isReviewRequired).orElse(true);
        return view(imp, after, null, Labels.plural(added, "question", "questions") + " added" + (review ? " · awaiting review" : ""));
    }
}
