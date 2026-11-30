package com.odel.reporting.service;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;

/** The Excel and PDF files, and the labels people read. */
class WritersTest {
    static Map<String, String> unzip(byte[] b) throws Exception {
        Map<String, String> m = new HashMap<>();
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(b))) {
            ZipEntry e;
            while ((e = z.getNextEntry()) != null) m.put(e.getName(), new String(z.readAllBytes(), StandardCharsets.UTF_8));
        }
        return m;
    }

    @Test
    void xlsxHasOneSheetWithHeaderRowsAndEscapedText() throws Exception {
        byte[] x = XlsxWriter.write("Enrolment by centre: 2026/2027 · 1st semester [draft]", List.of("Centre", "Students"),
                List.of(Arrays.asList("Akure & <Ondo>", 412), Arrays.asList("Lagos (Ikeja)", 356), Arrays.asList("All", null)));
        Map<String, String> parts = unzip(x);
        assertThat(parts).containsKeys("[Content_Types].xml", "xl/workbook.xml", "xl/worksheets/sheet1.xml", "xl/styles.xml");
        String sheet = parts.get("xl/worksheets/sheet1.xml");
        assertThat(sheet).contains("<c r=\"A1\" t=\"inlineStr\" s=\"1\">").contains("Akure &amp; &lt;Ondo&gt;").contains("<c r=\"B2\"><v>412</v></c>");
        assertThat(sheet).doesNotContain("r=\"B4\"");
        assertThat(parts.get("xl/workbook.xml")).contains("name=\"Enrolment by centre  2026 2027").doesNotContain("[draft]");
        assertThat(XlsxWriter.col(0)).isEqualTo("A");
        assertThat(XlsxWriter.col(25)).isEqualTo("Z");
        assertThat(XlsxWriter.col(26)).isEqualTo("AA");
    }

    @Test
    void pdfIsAPdf() {
        byte[] p = PdfTable.write("Wesley University", "Enrolment by centre", "2026/2027 · 1st semester", List.of("Centre", "Students"),
                List.of(Arrays.asList("Akure", 412)), Arrays.asList("All", 412));
        assertThat(new String(p, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
        assertThat(PdfTable.write(null, "Empty", null, List.of("A"), List.of(), null).length).isGreaterThan(500);
    }

    @Test
    void labels() {
        Instant now = ZonedDateTime.of(2027, 2, 9, 10, 0, 0, 0, Aggregator.LAGOS).toInstant();
        assertThat(Labels.when(ZonedDateTime.of(2027, 2, 9, 6, 0, 0, 0, Aggregator.LAGOS).toInstant(), now)).isEqualTo("Today · 6:00 am");
        assertThat(Labels.when(ZonedDateTime.of(2027, 2, 8, 21, 14, 0, 0, Aggregator.LAGOS).toInstant(), now)).isEqualTo("Yesterday · 9:14 pm");
        assertThat(Labels.when(ZonedDateTime.of(2027, 2, 1, 6, 0, 0, 0, Aggregator.LAGOS).toInstant(), now)).isEqualTo("Mon 1 Feb · 6:00 am");
        assertThat(Labels.lastActive(null, now)).isEqualTo("Never");
        assertThat(Labels.change(-4, " pts", "last week")).isEqualTo("-4 pts on last week");
        assertThat(Labels.change(38, "", "last semester")).isEqualTo("+38 on last semester");
        assertThat(Labels.week(3, java.time.LocalDate.of(2027, 1, 25))).isEqualTo("Week 3 · 25 Jan");
        assertThat(Labels.results("SUBMITTED", "HOD")).isEqualTo("With the HOD");
        assertThat(Labels.status("NEEDS_A_CALL")).isEqualTo("Needs a call");
    }

    @Test
    void courseFilters() {
        assertThat(ListService.size(null)).isEqualTo(25);
        assertThat(ListService.size(1000)).isEqualTo(100);
        assertThat(ListService.page(-2)).isZero();
        assertThat(ListService.matches("ade", "Adeola Okafor", null)).isTrue();
        assertThat(ListService.matches("0153", "Adeola", "WU/ODL/24/0153")).isTrue();
        assertThat(ListService.matches("zz", "Adeola")).isFalse();
    }
}
