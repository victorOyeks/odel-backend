package com.odel.cbt.service;

import com.lowagie.text.*;
import com.lowagie.text.pdf.*;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.util.List;

/**
 * A4 documents in the house style of the registration slip: the university's initials in its colour and its name, a title, a details
 * block, tables and notes, a footer line. Used for the exam slip (X-03), the attendance sheet (CO-03) and the session report (CO-06).
 */
public final class Pdfs {
    private Pdfs() {}

    public record Table(String[] headers, float[] widths, List<String[]> rows) {}

    public record Doc(String universityName, String directorate, String primaryColor, String title, List<String[]> details, List<Table> tables,
                      List<String> notes, List<String> signatureLines, String footer, boolean landscape) {}

    static final Color INK = new Color(0x1D, 0x1D, 0x24), GREY = new Color(0x55, 0x5B, 0x6B), LINE = new Color(0xE2, 0xE4, 0xEA);

    public static byte[] render(Doc d) {
        Color brand = color(d.primaryColor());
        Font uni = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 13, INK);
        Font small = FontFactory.getFont(FontFactory.HELVETICA, 9, GREY);
        Font title = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 15, INK);
        Font label = FontFactory.getFont(FontFactory.HELVETICA, 9.5f, GREY);
        Font value = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 9.5f, INK);
        Font head = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 9, GREY);
        Font cell = FontFactory.getFont(FontFactory.HELVETICA, 9.5f, INK);
        Font note = FontFactory.getFont(FontFactory.HELVETICA, 9, GREY);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document doc = new Document(d.landscape() ? PageSize.A4.rotate() : PageSize.A4, 48, 48, 44, 60);
        PdfWriter writer = PdfWriter.getInstance(doc, out);
        writer.setPageEvent(new PdfPageEventHelper() {
            @Override
            public void onEndPage(PdfWriter w, Document document) {
                ColumnText.showTextAligned(w.getDirectContent(), Element.ALIGN_LEFT, new Phrase(d.footer() == null ? "" : d.footer(), small),
                        document.left(), document.bottom() - 24, 0);
                ColumnText.showTextAligned(w.getDirectContent(), Element.ALIGN_RIGHT, new Phrase("Page " + w.getPageNumber(), small),
                        document.right(), document.bottom() - 24, 0);
            }
        });
        doc.addTitle(d.title());
        doc.open();

        PdfPTable header = new PdfPTable(new float[]{1f, 11f});
        header.setWidthPercentage(100);
        PdfPCell crest = new PdfPCell(new Phrase(initials(d.universityName()), FontFactory.getFont(FontFactory.HELVETICA_BOLD, 14, Color.WHITE)));
        crest.setBackgroundColor(brand);
        crest.setHorizontalAlignment(Element.ALIGN_CENTER);
        crest.setVerticalAlignment(Element.ALIGN_MIDDLE);
        crest.setFixedHeight(40);
        crest.setBorder(Rectangle.NO_BORDER);
        header.addCell(crest);
        PdfPCell name = new PdfPCell();
        name.setBorder(Rectangle.NO_BORDER);
        name.setPaddingLeft(10);
        name.addElement(new Paragraph(d.universityName(), uni));
        name.addElement(new Paragraph(d.directorate(), small));
        header.addCell(name);
        doc.add(header);

        PdfPTable rule = new PdfPTable(1);
        rule.setWidthPercentage(100);
        rule.setSpacingBefore(8);
        PdfPCell r = new PdfPCell();
        r.setBorder(Rectangle.BOTTOM);
        r.setBorderColorBottom(brand);
        r.setBorderWidthBottom(1.5f);
        r.setFixedHeight(2);
        rule.addCell(r);
        doc.add(rule);

        Paragraph t = new Paragraph(d.title(), title);
        t.setSpacingBefore(12);
        t.setSpacingAfter(8);
        doc.add(t);

        if (d.details() != null && !d.details().isEmpty()) {
            PdfPTable details = new PdfPTable(new float[]{2.4f, 7.6f});
            details.setWidthPercentage(100);
            for (String[] row : d.details()) {
                PdfPCell a = new PdfPCell(new Phrase(row[0], label));
                PdfPCell b = new PdfPCell(new Phrase(row[1] == null ? "" : row[1], value));
                a.setBorder(Rectangle.NO_BORDER);
                b.setBorder(Rectangle.NO_BORDER);
                a.setPaddingBottom(3);
                b.setPaddingBottom(3);
                details.addCell(a);
                details.addCell(b);
            }
            doc.add(details);
        }

        if (d.tables() != null) for (Table tb : d.tables()) {
            PdfPTable table = new PdfPTable(tb.widths());
            table.setWidthPercentage(100);
            table.setSpacingBefore(12);
            table.setHeaderRows(1);
            for (String h : tb.headers()) {
                PdfPCell c = new PdfPCell(new Phrase(h, head));
                c.setBackgroundColor(new Color(0xEC, 0xED, 0xF2));
                c.setBorder(Rectangle.BOTTOM);
                c.setBorderColor(LINE);
                c.setPadding(5);
                table.addCell(c);
            }
            for (String[] row : tb.rows()) {
                for (String v : row) {
                    PdfPCell c = new PdfPCell(new Phrase(v == null ? "" : v, cell));
                    c.setBorder(Rectangle.BOTTOM);
                    c.setBorderColor(LINE);
                    c.setPadding(5);
                    c.setMinimumHeight(18);
                    table.addCell(c);
                }
            }
            doc.add(table);
        }

        if (d.notes() != null) for (String n : d.notes()) {
            Paragraph p = new Paragraph(n, note);
            p.setSpacingBefore(6);
            doc.add(p);
        }
        if (d.signatureLines() != null) for (String s : d.signatureLines()) {
            Paragraph p = new Paragraph(s + "  ______________________________   Signature  ______________", note);
            p.setSpacingBefore(18);
            doc.add(p);
        }
        doc.close();
        return out.toByteArray();
    }

    static String initials(String name) {
        StringBuilder sb = new StringBuilder();
        if (name != null) for (String w : name.split("\\s+")) if (!w.isEmpty() && Character.isUpperCase(w.charAt(0)) && sb.length() < 2) sb.append(w.charAt(0));
        return sb.isEmpty() ? "U" : sb.toString();
    }

    private static Color color(String hex) {
        try {
            return Color.decode(hex == null ? "#1A2368" : hex);
        } catch (RuntimeException e) {
            return new Color(0x1A, 0x23, 0x68);
        }
    }
}
