package com.odel.results.service;

import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.FontFactory;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.ColumnText;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfPageEventHelper;
import com.lowagie.text.pdf.PdfWriter;
import com.odel.results.dto.TranscriptDtos.CourseLine;
import com.odel.results.dto.TranscriptDtos.SemesterBlock;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.util.List;

/**
 * A transcript as an A4 PDF: the university, the title, the student's details, each semester's courses (code, title, units, total, grade,
 * point) with GPA and CGPA, the final CGPA, who signed it, and the verification code on every page. A student copy carries
 * "STUDENT COPY · NOT OFFICIAL" across every page.
 */
public final class TranscriptPdf {
    private TranscriptPdf() {}

    public record Data(
            String universityName,
            String directorate,
            String primaryColor,
            String title,
            List<String[]> details,
            List<SemesterBlock> semesters,
            String summary,
            String signedLine,
            String footer,
            boolean watermark) {}

    public static byte[] render(Data data) {
        Color brand = StatementPdf.color(data.primaryColor());
        Color ink = new Color(0x1D, 0x1D, 0x24);
        Color grey = new Color(0x55, 0x5B, 0x6B);
        Font university = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 13, ink);
        Font small = FontFactory.getFont(FontFactory.HELVETICA, 9, grey);
        Font title = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 15, ink);
        Font label = FontFactory.getFont(FontFactory.HELVETICA, 9.5f, grey);
        Font value = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 9.5f, ink);
        Font semesterFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 10.5f, ink);
        Font head = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 8.5f, Color.WHITE);
        Font cell = FontFactory.getFont(FontFactory.HELVETICA, 9, ink);
        Font mark = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 34, new Color(0xD9, 0x3A, 0x2B));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document document = new Document(PageSize.A4, 54, 54, 48, 60);
        PdfWriter writer = PdfWriter.getInstance(document, out);
        writer.setPageEvent(new PdfPageEventHelper() {
            @Override
            public void onEndPage(PdfWriter pdf, Document page) {
                ColumnText.showTextAligned(pdf.getDirectContent(), Element.ALIGN_LEFT, new Phrase(data.footer(), small), page.left(), page.bottom() - 24, 0);
                if (data.watermark()) {
                    ColumnText.showTextAligned(pdf.getDirectContentUnder(), Element.ALIGN_CENTER, new Phrase("STUDENT COPY · NOT OFFICIAL", mark),
                            297, 421, 45);
                }
            }
        });
        document.addTitle(data.title());
        document.open();
        document.add(new Paragraph(data.universityName(), university));
        document.add(new Paragraph(data.directorate(), small));
        Paragraph heading = new Paragraph(data.title(), title);
        heading.setSpacingBefore(14);
        heading.setSpacingAfter(8);
        document.add(heading);
        document.add(details(data.details(), label, value));
        for (SemesterBlock semester : data.semesters()) {
            Paragraph name = new Paragraph(semester.label() + (semester.level() == null ? "" : " · " + semester.level() + " level"), semesterFont);
            name.setSpacingBefore(10);
            name.setSpacingAfter(4);
            document.add(name);
            document.add(courses(semester.courses(), brand, head, cell));
            String gpa = "GPA " + StatementPdf.nz(semester.gpa() == null ? null : semester.gpa().toPlainString())
                    + " · CGPA " + StatementPdf.nz(semester.cgpa() == null ? null : semester.cgpa().toPlainString());
            Paragraph line = new Paragraph(gpa, value);
            line.setSpacingBefore(3);
            document.add(line);
        }
        Paragraph summary = new Paragraph(data.summary(), value);
        summary.setSpacingBefore(14);
        document.add(summary);
        if (data.signedLine() != null) {
            Paragraph signed = new Paragraph(data.signedLine(), label);
            signed.setSpacingBefore(6);
            document.add(signed);
        }
        document.close();
        return out.toByteArray();
    }

    private static PdfPTable details(List<String[]> rows, Font label, Font value) {
        PdfPTable table = new PdfPTable(new float[]{2f, 5f});
        table.setWidthPercentage(100);
        for (String[] row : rows) {
            PdfPCell key = new PdfPCell(new Phrase(row[0], label));
            PdfPCell text = new PdfPCell(new Phrase(row[1], value));
            key.setBorder(Rectangle.NO_BORDER);
            text.setBorder(Rectangle.NO_BORDER);
            key.setPaddingBottom(4);
            text.setPaddingBottom(4);
            table.addCell(key);
            table.addCell(text);
        }
        table.setSpacingAfter(6);
        return table;
    }

    private static PdfPTable courses(List<CourseLine> lines, Color brand, Font head, Font cell) {
        PdfPTable table = new PdfPTable(new float[]{1.4f, 4.6f, 0.9f, 0.9f, 0.9f, 0.9f});
        table.setWidthPercentage(100);
        for (String header : new String[]{"Code", "Title", "Units", "Total", "Grade", "Point"}) {
            PdfPCell column = new PdfPCell(new Phrase(header, head));
            column.setBackgroundColor(brand);
            column.setBorderColor(brand);
            column.setPadding(4);
            table.addCell(column);
        }
        for (CourseLine line : lines) {
            String total = line.total() == null ? "" : line.total().toString();
            String point = line.point() == null ? "" : line.point().toString();
            String[] values = {line.code(), StatementPdf.nz(line.title()), Integer.toString(line.units()), total, StatementPdf.nz(line.grade()), point};
            for (String text : values) {
                PdfPCell column = new PdfPCell(new Phrase(text, cell));
                column.setPadding(4);
                column.setBorderColor(new Color(0xE2, 0xE4, 0xEA));
                table.addCell(column);
            }
        }
        return table;
    }
}
