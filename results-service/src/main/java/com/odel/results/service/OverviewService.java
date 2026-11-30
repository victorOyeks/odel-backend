package com.odel.results.service;

import com.odel.results.dto.MiscDtos.*;
import com.odel.results.entity.Sheet;
import com.odel.results.entity.SheetRow;
import com.odel.results.repository.SheetRepository;
import com.odel.results.repository.SheetRowRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * reporting-service (B7), read only: the results semester's sheets (status and the chain step they wait at) and pass counts from its
 * published sheets, per centre × programme × course. Without a semester: the latest one with published results, else the latest with
 * any sheet. A grade point above 0 is a pass; a row with no grade yet is not counted.
 */
@Service
public class OverviewService {
    private final SheetRepository sheets;
    private final SheetRowRepository rows;
    private final SettingsService settings;

    public OverviewService(SheetRepository sheets, SheetRowRepository rows, SettingsService settings) {
        this.sheets = sheets;
        this.rows = rows;
        this.settings = settings;
    }

    @Transactional(readOnly = true)
    public Overview overview(UUID semesterId) {
        List<Sheet> all = semesterId != null ? sheets.forSemester(semesterId) : sheets.allInTenant();
        UUID sem = semesterId != null ? semesterId : pick(all);
        if (sem == null) return new Overview(null, null, null, List.of(), List.of());
        List<Sheet> list = all.stream().filter(s -> sem.equals(s.getSemesterId())).toList();
        List<String> steps = settings.steps();
        List<OverviewSheet> out = list.stream().map(s -> new OverviewSheet(s.getCourseId(), s.getCourseCode(), s.getDepartmentId(), s.getFacultyId(),
                s.getStatus().name(), s.getStatus() == Sheet.Status.SUBMITTED && !steps.isEmpty() ? steps.get(Math.min(s.getStep(), steps.size() - 1)) : null)).toList();
        Map<UUID, Sheet> published = new HashMap<>();
        for (Sheet s : list) if (s.getStatus() == Sheet.Status.PUBLISHED) published.put(s.getId(), s);
        List<Outcome> outcomes = published.isEmpty() ? List.of() : outcomes(published, rows.forSheets(published.keySet()));
        Sheet any = list.isEmpty() ? null : list.get(0);
        return new Overview(sem, any == null ? null : any.getSessionName(), any == null ? null : any.getSemesterNumber(), out, outcomes);
    }

    /** The latest semester (session name, then semester number) with a published sheet; else the latest with any sheet. */
    static UUID pick(List<Sheet> all) {
        Comparator<Sheet> latest = Comparator.comparing((Sheet s) -> s.getSessionName() == null ? "" : s.getSessionName()).thenComparingInt(Sheet::getSemesterNumber);
        return all.stream().filter(s -> s.getStatus() == Sheet.Status.PUBLISHED).max(latest)
                .or(() -> all.stream().max(latest)).map(Sheet::getSemesterId).orElse(null);
    }

    static List<Outcome> outcomes(Map<UUID, Sheet> published, List<SheetRow> rs) {
        record Key(UUID centre, UUID programme, UUID course) {}
        Map<Key, int[]> n = new LinkedHashMap<>();
        for (SheetRow r : rs) {
            Sheet s = published.get(r.getSheetId());
            if (s == null || r.getPoint() == null) continue;
            int[] c = n.computeIfAbsent(new Key(r.getCentreId(), r.getProgrammeId(), s.getCourseId()), k -> new int[2]);
            c[0]++;
            if (r.getPoint() > 0) c[1]++;
        }
        List<Outcome> out = new ArrayList<>();
        n.forEach((k, c) -> out.add(new Outcome(k.centre(), k.programme(), k.course(), c[0], c[1])));
        return out;
    }
}
