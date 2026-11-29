package com.odel.results.service;

import com.lowagie.text.*;
import com.lowagie.text.pdf.*;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.util.List;

/**
 * The statement of result (G-02b, G-02e) as an A4 PDF: the university, the title with the semester, the student's details, the courses
 * (CA, exam, total, grade, point), GPA and CGPA, the amended line when a change replaced an earlier statement, and the verification code.
 */
public final class StatementPdf {
    private StatementPdf() {}

    public record Line(String code, String title, int units, String ca, String exam, String total, String grade, String point) {}

    public record Data(String universityName, String directorate, String primaryColor, String title, List<String[]> details, List<Line> courses,
                       String summary, String amended, String footer) {}

    public static byte[] render(Data d) {
        Color brand = color(d.primaryColor());
        Color ink = new Color(0x1D, 0x1D, 0x24);
        Color grey = new Color(0x55, 0x5B, 0x6B);
        Font uni = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 13, ink);
        Font small = FontFactory.getFont(FontFactory.HELVETICA, 9, grey);
        Font title = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 15, ink);
        Font label = FontFactory.getFont(FontFactory.HELVETICA, 9.5f, grey);
        Font value = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 9.5f, ink);
        Font head = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 9, Color.WHITE);
        Font cell = FontFactory.getFont(FontFactory.HELVETICA, 9.5f, ink);
        Font warn = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 10, new Color(0xB4, 0x23, 0x18));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document doc = new Document(PageSize.A4, 54, 54, 48, 60);
        PdfWriter writer = PdfWriter.getInstance(doc, out);
        writer.setPageEvent(new PdfPageEventHelper() {
            @Override
            public void onEndPage(PdfWriter w, Document document) {
                ColumnText.showTextAligned(w.getDirectContent(), Element.ALIGN_LEFT, new Phrase(d.footer(), small), document.left(), document.bottom() - 24, 0);
            }
        });
        doc.addTitle(d.title());
        doc.addCreator(d.universityName() + " ODeL");
        doc.open();
        doc.add(new Paragraph(d.universityName(), uni));
        doc.add(new Paragraph(d.directorate(), small));
        Paragraph t = new Paragraph(d.title(), title);
        t.setSpacingBefore(14);
        t.setSpacingAfter(8);
        doc.add(t);
        if (d.amended() != null) {
            Paragraph a = new Paragraph(d.amended(), warn);
            a.setSpacingAfter(8);
            doc.add(a);
        }
        PdfPTable details = new PdfPTable(new float[]{2f, 5f});
        details.setWidthPercentage(100);
        for (String[] kv : d.details()) {
            PdfPCell k = new PdfPCell(new Phrase(kv[0], label));
            PdfPCell v = new PdfPCell(new Phrase(kv[1], value));
            k.setBorder(Rectangle.NO_BORDER);
            v.setBorder(Rectangle.NO_BORDER);
            k.setPaddingBottom(4);
            v.setPaddingBottom(4);
            details.addCell(k);
            details.addCell(v);
        }
        details.setSpacingAfter(12);
        doc.add(details);
        PdfPTable table = new PdfPTable(new float[]{1.4f, 4.2f, 0.9f, 0.9f, 0.9f, 0.9f, 0.9f, 0.9f});
        table.setWidthPercentage(100);
        for (String h : new String[]{"Code", "Title", "Units", "CA", "Exam", "Total", "Grade", "Point"}) {
            PdfPCell c = new PdfPCell(new Phrase(h, head));
            c.setBackgroundColor(brand);
            c.setPadding(5);
            c.setBorderColor(brand);
            table.addCell(c);
        }
        for (Line l : d.courses()) {
            for (String v : new String[]{l.code(), l.title(), Integer.toString(l.units()), nz(l.ca()), nz(l.exam()), nz(l.total()), nz(l.grade()), nz(l.point())}) {
                PdfPCell c = new PdfPCell(new Phrase(v, cell));
                c.setPadding(5);
                c.setBorderColor(new Color(0xE2, 0xE4, 0xEA));
                table.addCell(c);
            }
        }
        doc.add(table);
        Paragraph s = new Paragraph(d.summary(), value);
        s.setSpacingBefore(10);
        doc.add(s);
        doc.close();
        return out.toByteArray();
    }

    static String nz(String s) {
        return s == null ? "" : s;
    }

    static Color color(String hex) {
        try {
            return Color.decode(hex == null ? "#1A2368" : hex);
        } catch (Exception e) {
            return new Color(0x1A, 0x23, 0x68);
        }
    }
}
