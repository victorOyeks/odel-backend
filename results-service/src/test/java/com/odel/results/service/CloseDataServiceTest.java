package com.odel.results.service;

import com.odel.results.dto.CloseDtos.CarryCourse;
import com.odel.results.entity.Sheet;
import com.odel.results.entity.SheetRow;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** B11: at the close, a failed course (F) and a still-Incomplete course (I) are both taken again; a pass is not. */
class CloseDataServiceTest {
    Sheet sheet(String code) {
        Sheet sheet = new Sheet();
        sheet.setId(UUID.randomUUID());
        sheet.setCourseId(UUID.randomUUID());
        sheet.setCourseCode(code);
        sheet.setCourseTitle(code + " title");
        sheet.setUnits(3);
        sheet.setSemesterNumber(1);
        return sheet;
    }

    SheetRow row(Sheet sheet, String grade, Integer point) {
        SheetRow row = new SheetRow();
        row.setSheetId(sheet.getId());
        row.setGrade(grade);
        row.setPoint(point);
        return row;
    }

    @Test
    void failedAndIncompleteCoursesCarryOver() {
        Sheet sta = sheet("STA 201");
        Sheet csc = sheet("CSC 203");
        Sheet gst = sheet("GST 201");
        Map<UUID, Sheet> sheets = Map.of(sta.getId(), sta, csc.getId(), csc, gst.getId(), gst);
        List<SheetRow> rows = List.of(row(sta, "F", 0), row(csc, "I", null), row(gst, "B", 4));
        List<CarryCourse> carry = CloseDataService.carryOvers(rows, sheets);
        assertThat(carry).extracting(CarryCourse::courseCode).containsExactly("STA 201", "CSC 203");
        assertThat(carry).extracting(CarryCourse::reason).containsExactly("FAILED", "INCOMPLETE");
        assertThat(carry.get(0).semester()).isEqualTo(1);
    }
}
