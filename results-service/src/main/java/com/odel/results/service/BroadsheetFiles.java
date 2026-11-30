package com.odel.results.service;

import com.odel.results.dto.ApprovalDtos.BroadCourse;
import com.odel.results.dto.ApprovalDtos.BroadStudent;
import com.odel.results.dto.ApprovalDtos.Broadsheet;
import com.odel.results.dto.ApprovalDtos.Cell;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** B10: the broadsheet as Excel or PDF: one row per student, a column per course ("72 A", or "missing"), then units, GPA, CGPA and flags. */
public final class BroadsheetFiles {
    private BroadsheetFiles() {}

    public static List<String> header(Broadsheet sheet) {
        List<String> header = new ArrayList<>();
        header.add("Matric number");
        header.add("Name");
        header.add("Centre");
        header.add("Programme");
        for (BroadCourse course : sheet.courses()) {
            header.add(course.code());
        }
        header.add("Units");
        header.add("GPA");
        header.add("CGPA");
        header.add("Standing");
        header.add("Notes");
        return header;
    }

    public static List<List<Object>> rows(Broadsheet sheet) {
        List<List<Object>> rows = new ArrayList<>();
        for (BroadStudent student : sheet.students()) {
            Map<Object, Cell> cells = new HashMap<>();
            for (Cell cell : student.cells()) {
                cells.put(cell.courseId(), cell);
            }
            List<Object> row = new ArrayList<>();
            row.add(student.matricNumber());
            row.add(student.fullName());
            row.add(student.centre() == null ? "" : student.centre());
            row.add(student.programme() == null ? "" : student.programme());
            for (BroadCourse course : sheet.courses()) {
                row.add(cellText(cells.get(course.id())));
            }
            row.add(student.units());
            row.add(student.gpa() == null ? "" : student.gpa().toPlainString());
            row.add(student.cgpa() == null ? "" : student.cgpa().toPlainString());
            row.add(standing(student.standing()));
            row.add(String.join("; ", student.flags()));
            rows.add(row);
        }
        return rows;
    }

    static String cellText(Cell cell) {
        if (cell == null) {
            return "";
        }
        if (cell.grade() == null) {
            return "missing";
        }
        if (cell.total() == null) {
            return cell.grade();
        }
        return cell.total() + " " + cell.grade();
    }

    static String standing(String standing) {
        if ("PROBATION".equals(standing)) {
            return "Probation";
        }
        if ("WITHDRAW".equals(standing)) {
            return "Advised to withdraw";
        }
        return "Good";
    }

    /** "Broadsheet · Computer Science · 200 level · 2026/2027 · 1st semester" (provisional until published). */
    public static String title(Broadsheet sheet, String programmeName) {
        String who = programmeName != null ? programmeName : sheet.department().name();
        String level = sheet.level() == null ? "" : " · " + sheet.level() + " level";
        return "Broadsheet · " + who + level + " · " + sheet.semester().label();
    }

    public static String fileName(Broadsheet sheet, String extension) {
        String level = sheet.level() == null ? "" : "-" + sheet.level();
        String semester = sheet.semester().label().toLowerCase().replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        return "broadsheet" + level + "-" + semester + "." + extension;
    }
}
