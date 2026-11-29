package com.odel.exam.service;

import com.odel.common.ApiException;
import com.odel.exam.dto.PeerDtos.CourseStudent;
import com.odel.exam.service.Model.GuidePoint;
import com.odel.exam.service.Model.Option;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Question rules, the question import's row report, the .xlsx reader and the paper score sheet's row report. */
class SpreadsheetTest {
    static final UUID LISTS = UUID.randomUUID(), TREES = UUID.randomUUID();

    static ImportRows.BankView bank() {
        return new ImportRows.BankView(Map.of("linked lists", LISTS, "trees", TREES), List.of("Linked lists", "Trees"),
                Map.of(QuestionRules.norm("A hash table with chaining stores what?"), 141));
    }

    // ---- question rules

    @Test
    void aSingleAnswerQuestionNeedsExactlyOneCorrectOption() {
        var none = new QuestionRules.Draft("SINGLE", "Which is true?", List.of(new Option(null, "a", false), new Option(null, "b", false)), 1.0, LISTS, "EASY", List.of());
        assertThat(QuestionRules.check(none, true)).containsEntry("options", "Mark the correct answer.");
        var two = new QuestionRules.Draft("SINGLE", "Which is true?", List.of(new Option(null, "a", true), new Option(null, "b", true)), 1.0, LISTS, "EASY", List.of());
        assertThat(QuestionRules.check(two, true)).containsKey("options");
        var ok = new QuestionRules.Draft("SINGLE", "Which is true?", List.of(new Option(null, "a", true), new Option(null, "b", false)), 1.0, LISTS, "EASY", List.of());
        assertThat(QuestionRules.check(ok, true)).isEmpty();
        assertThat(QuestionRules.check(ok, false)).containsKey("topicId");
    }

    @Test
    void aTheoryQuestionsGuideMustAddUpToItsMarks() {
        var bad = new QuestionRules.Draft("THEORY", "Explain a stack.", List.of(), 15.0, LISTS, "HARD",
                List.of(new GuidePoint("Push", 3), new GuidePoint("Pop", 9)));
        assertThat(QuestionRules.check(bad, true).get("markingGuide")).isEqualTo("The marking guide adds up to 12 but the question carries 15.");
        var noMarks = new QuestionRules.Draft("THEORY", "Explain a stack.", List.of(), null, LISTS, "HARD", List.of());
        assertThat(QuestionRules.check(noMarks, true)).containsKey("marks");
    }

    @Test
    void severalAnswersNeedsTwoCorrect() {
        var d = new QuestionRules.Draft("MULTIPLE", "Pick all.", List.of(new Option(null, "a", true), new Option(null, "b", false), new Option(null, "c", false)),
                1.0, LISTS, "EASY", List.of());
        assertThat(QuestionRules.check(d, true).get("options")).startsWith("Mark at least two");
    }

    @Test
    void guidesAndTopicsAreReadKindly() {
        assertThat(QuestionRules.parseGuide("Push opening brackets (3); Check the top (4 marks)"))
                .containsExactly(new GuidePoint("Push opening brackets", 3), new GuidePoint("Check the top", 4));
        assertThat(QuestionRules.parseGuide("just words")).isNull();
        assertThat(QuestionRules.closest("Tree", List.of("Linked lists", "Trees"))).isEqualTo("Trees");
        assertThat(QuestionRules.closest("Graphs", List.of("Linked lists", "Trees"))).isNull();
        assertThat(QuestionRules.parseType("True/False")).isEqualTo("TRUE_FALSE");
        assertThat(QuestionRules.parseType("essay")).isEqualTo("THEORY");
        assertThat(QuestionRules.norm("Which traversal visits the ROOT first?")).isEqualTo(QuestionRules.norm("which traversal visits the root first"));
    }

    // ---- question import

    static List<List<String>> sheet(String... lines) {
        List<List<String>> out = new ArrayList<>();
        out.add(Arrays.asList(ImportRows.TEMPLATE_HEADER.split(",")));
        for (String l : lines) out.addAll(com.odel.common.files.Csv.parse(l));
        return out;
    }

    @Test
    void theRowReportNamesEachProblem() {
        List<ImportRows.Row> rows = ImportRows.rows(sheet(
                "single,Linked lists,easy,1,What does a queue's dequeue operation return?,The front,The back,Nothing,,,,,",
                "single,Tree,easy,1,Which traversal visits the root first?,Pre-order,In-order,Post-order,,,,A,",
                "single,Linked lists,medium,,A hash table with chaining stores what?,Lists,Trees,,,,,A,",
                "theory,Trees,hard,,Explain amortised analysis.,,,,,,,,",
                "multiple,Trees,hard,1,Which are balanced trees?,AVL,Red-black,Heap,,,,A;B,",
                "true/false,Linked lists,easy,1,A linked list needs contiguous memory.,,,,,,,False,",
                "theory,Trees,hard,15,Explain how to insert into a binary search tree.,,,,,,,,\"Find the place (5); Insert (5); Keep it balanced (5)\"",
                "single,Linked lists,easy,1,What does a queue's dequeue operation return?,The front,The back,,,,,A,"));
        List<ImportRows.Checked> c = ImportRows.checkAll(rows, bank());
        assertThat(c.get(0).row().problems()).containsExactly("No correct answer selected");
        assertThat(c.get(0).row().row()).isEqualTo(2);
        assertThat(c.get(1).row().problems()).containsExactly("Topic “Tree” is not in this bank (did you mean “Trees”?)");
        assertThat(c.get(2).row().problems()).containsExactly("Same as question 141 already in the bank");
        assertThat(c.get(3).row().problems()).containsExactly("Theory question has no marks");
        assertThat(c.get(4).row().status()).isEqualTo("READY");
        assertThat(c.get(4).draft().options()).extracting(Option::correct).containsExactly(true, true, false);
        assertThat(c.get(5).row().status()).isEqualTo("READY");
        assertThat(c.get(5).draft().options()).extracting(Option::text).containsExactly("True", "False");
        assertThat(c.get(6).row().status()).isEqualTo("READY");
        assertThat(c.get(6).draft().guide()).hasSize(3);
        assertThat(c.get(7).row().problems()).contains("Same as row 2");
    }

    @Test
    void aFileWithoutTheColumnsIsRefused() {
        assertThatThrownBy(() -> ImportRows.rows(List.of(List.of("name", "score"), List.of("x", "1"))))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo("wrong_columns");
    }

    // ---- .xlsx

    static byte[] xlsx(String sheetXml, String shared) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(bos)) {
            put(z, "[Content_Types].xml", "<Types/>");
            put(z, "xl/workbook.xml", "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" "
                    + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets><sheet name=\"Scores\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>");
            put(z, "xl/_rels/workbook.xml.rels", "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                    + "<Relationship Id=\"rId1\" Type=\"worksheet\" Target=\"worksheets/sheet1.xml\"/></Relationships>");
            put(z, "xl/sharedStrings.xml", shared);
            put(z, "xl/worksheets/sheet1.xml", sheetXml);
        }
        return bos.toByteArray();
    }

    static void put(ZipOutputStream z, String name, String body) throws Exception {
        z.putNextEntry(new ZipEntry(name));
        z.write(body.getBytes(StandardCharsets.UTF_8));
        z.closeEntry();
    }

    @Test
    void anExcelSheetIsReadWithSharedStringsNumbersAndGaps() throws Exception {
        String shared = "<sst xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><si><t>matric_number</t></si><si><t>score</t></si>"
                + "<si><t>WU/ODL/24/0153</t></si><si><r><t>WU/ODL/</t></r><r><t>24/0166</t></r></si></sst>";
        String sheet = "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>"
                + "<row r=\"1\"><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"C1\" t=\"s\"><v>1</v></c></row>"
                + "<row r=\"2\"><c r=\"A2\" t=\"s\"><v>2</v></c><c r=\"C2\"><v>58</v></c></row>"
                + "<row r=\"4\"><c r=\"A4\" t=\"s\"><v>3</v></c><c r=\"C4\"><v>44.5</v></c></row>"
                + "<row r=\"5\"><c r=\"A5\" t=\"inlineStr\"><is><t>WU/ODL/24/0207</t></is></c><c r=\"C5\" t=\"str\"><v>ABS</v></c></row>"
                + "</sheetData></worksheet>";
        List<List<String>> rows = SheetReader.read("scores.xlsx", xlsx(sheet, shared));
        assertThat(rows.get(0)).containsExactly("matric_number", "", "score");
        assertThat(rows.get(1)).containsExactly("WU/ODL/24/0153", "", "58");
        assertThat(rows.get(2)).isEmpty();
        assertThat(rows.get(3)).containsExactly("WU/ODL/24/0166", "", "44.5");
        assertThat(rows.get(4)).containsExactly("WU/ODL/24/0207", "", "ABS");
        List<ScoreRows.Row> parsed = ScoreRows.fromSheet(rows);
        assertThat(parsed).extracting(ScoreRows.Row::row).containsExactly(2, 4, 5);
    }

    @Test
    void aBrokenFileSaysWhatToDo() {
        assertThatThrownBy(() -> SheetReader.read("x.xlsx", "PK\u0003\u0004 not really".getBytes(StandardCharsets.ISO_8859_1)))
                .isInstanceOf(ApiException.class).hasMessageContaining("Save it as .xlsx or CSV");
    }

    // ---- paper scores

    static CourseStudent st(String matric, String name, String centre) {
        return new CourseStudent(UUID.nameUUIDFromBytes(matric.getBytes()), null, matric, name, null, null, centre);
    }

    @Test
    void scoreRowsAreCheckedAndMissingStudentsListed() {
        List<CourseStudent> cls = List.of(st("WU/ODL/24/0153", "Adeola Okafor", "Akure"), st("WU/ODL/24/0166", "Tunde Ajayi", "Akure"),
                st("WU/ODL/24/0207", "Blessing Okon", "Ondo"), st("WU/ODL/24/0215", "Femi Ade", "Lagos"), st("WU/ODL/24/0071", "Ngozi Eze", "Ondo"),
                st("WU/ODL/24/0300", "Yusuf Garba", "Akure"));
        List<ScoreRows.Row> raw = ScoreRows.fromSheet(com.odel.common.files.Csv.parse("""
                matric_number,full_name,centre,score
                WU/ODL/24/0153,Adeola Okafor,Akure,58
                wu/odl/24/0166 ,Tunde Ajayi,Akure,44.5
                WU/ODL/24/0998,Someone,Akure,52
                WU/ODL/23/0410,Other,Akure,61
                WU/ODL/24/0215,Femi Ade,Lagos,74
                WU/ODL/24/0071,Ngozi Eze,Ondo,48
                WU/ODL/24/0071,Ngozi Eze,Ondo,49
                WU/ODL/24/0207,Blessing Okon,Ondo,ABS
                """));
        List<ScoreRows.Row> rows = ScoreRows.check(raw, cls, Set.of("WU/ODL/23/0410"), 70, "GST 201");
        assertThat(rows.get(0).status()).isEqualTo("READY");
        assertThat(rows.get(1).status()).isEqualTo("READY");
        assertThat(rows.get(1).score()).isEqualTo(44.5);
        assertThat(rows.get(2).problems()).containsExactly("No student with this matric number");
        assertThat(rows.get(3).problems()).containsExactly("Not registered for GST 201 this semester");
        assertThat(rows.get(4).problems()).containsExactly("Score is above 70");
        assertThat(rows.get(5).problems()).containsExactly("Appears twice (rows 7 and 8)");
        assertThat(rows.get(7).absent()).isTrue();
        assertThat(rows.get(7).status()).isEqualTo("READY");
        List<ScoreRows.Missing> missing = ScoreRows.missing(rows, cls, Map.of());
        assertThat(missing).extracting(ScoreRows.Missing::fullName).containsExactly("Ngozi Eze", "Femi Ade", "Yusuf Garba");
    }
}
