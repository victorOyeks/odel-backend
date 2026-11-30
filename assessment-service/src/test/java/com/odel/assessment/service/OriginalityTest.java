package com.odel.assessment.service;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

/** The similarity score: 5-word shingles, the percent of an upload found elsewhere, the matching passages, and reading DOCX and TXT. */
class OriginalityTest {
    static final String GRACE = "When the last node of a linked list is deleted the tail pointer must also be moved back to the previous node "
            + "otherwise the list keeps a reference to a node that no longer exists and later inserts at the end are lost.";
    static final String TUNDE_OWN = "My insert method walks to the end of the list and adds the new node there. ";
    static final String ADEOLA = "A stack is a last in first out structure. Recursion uses the call stack to remember where each call must return to, "
            + "so a deep recursion can run out of stack space and fail with an error that the programmer has to handle.";

    @Test
    void identicalTextIsOneHundredPercentAndUnrelatedTextIsZero() {
        Set<Long> grace = hashes(GRACE);

        assertThat(Originality.percent(matched(GRACE, grace), hashes(GRACE).size())).isEqualTo(100);
        assertThat(Originality.percent(matched(ADEOLA, grace), hashes(ADEOLA).size())).isZero();
    }

    @Test
    void copyingPartOfAnotherSubmissionGivesThePartCopied() {
        String tunde = TUNDE_OWN + GRACE;
        Set<Long> grace = hashes(GRACE);

        int percent = Originality.percent(matched(tunde, grace), hashes(tunde).size());

        assertThat(percent).isBetween(55, 80);
    }

    @Test
    void caseAndPunctuationDoNotHideACopy() {
        String shouted = GRACE.toUpperCase().replace(" ", ",  ");

        assertThat(Originality.percent(matched(shouted, hashes(GRACE)), hashes(shouted).size())).isEqualTo(100);
    }

    @Test
    void theMatchingPassageIsTheCopiedStretch() {
        String tunde = TUNDE_OWN + GRACE;

        List<String> passages = Originality.passages(tunde, hashes(GRACE));

        assertThat(passages).hasSize(1);
        assertThat(passages.get(0)).startsWith("when the last node of a linked list is deleted").endsWith("inserts at the end are lost");
        assertThat(passages.get(0)).doesNotContain("my insert method");
    }

    @Test
    void textsShorterThanAShingleHaveNothingToCompare() {
        assertThat(Originality.shingles(Originality.words("too short to check"))).isEmpty();
        assertThat(Originality.percent(0, 0)).isZero();
    }

    @Test
    void wordAndTextFilesAreRead() throws Exception {
        byte[] docx = docx("<w:document><w:body><w:p><w:r><w:t>Recursion uses the call stack</w:t></w:r></w:p>"
                + "<w:p><w:r><w:t>Tom &amp; Jerry</w:t></w:r></w:p></w:body></w:document>");

        assertThat(TextExtractor.text("essay.docx", docx)).contains("Recursion uses the call stack").contains("Tom & Jerry");
        assertThat(TextExtractor.text("essay.TXT", "plain words".getBytes(StandardCharsets.UTF_8))).isEqualTo("plain words");
        assertThat(TextExtractor.text("photo.jpg", new byte[]{1, 2, 3})).isEmpty();
    }

    @Test
    void pdfTextIsRead() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        com.lowagie.text.Document document = new com.lowagie.text.Document();
        com.lowagie.text.pdf.PdfWriter.getInstance(document, bytes);
        document.open();
        document.add(new com.lowagie.text.Paragraph("The tail pointer must be moved back"));
        document.close();

        assertThat(TextExtractor.text("work.pdf", bytes.toByteArray())).contains("tail pointer must be moved back");
    }

    private static Set<Long> hashes(String text) {
        return Originality.distinct(Originality.shingles(Originality.words(text)));
    }

    private static int matched(String text, Set<Long> other) {
        int count = 0;
        for (Long hash : hashes(text)) {
            if (other.contains(hash)) {
                count++;
            }
        }
        return count;
    }

    private static byte[] docx(String documentXml) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            zip.write(documentXml.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }
}
