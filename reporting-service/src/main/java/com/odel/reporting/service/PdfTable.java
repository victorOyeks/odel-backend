package com.odel.reporting.service;

import com.lowagie.text.*;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.util.List;

/** A report as an A4 landscape PDF: the university, the title, the semester and when the numbers were worked out, then the table (header repeated on each page). */
public final class PdfTable {
    private PdfTable() {}

    public static byte[] write(String university, String title, String subtitle, List<String> header, List<List<Object>> rows, List<Object> totals) {
        Color ink = new Color(0x1A, 0x23, 0x68), grey = new Color(0x5B, 0x61, 0x70);
        Font uni = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 12, ink);
        Font head = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 8.5f, Color.WHITE);
        Font cell = FontFactory.getFont(FontFactory.HELVETICA, 8.5f, Color.BLACK);
        Font bold = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 8.5f, Color.BLACK);
        Font big = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 15, ink);
        Font small = FontFactory.getFont(FontFactory.HELVETICA, 9, grey);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document doc = new Document(PageSize.A4.rotate(), 36, 36, 36, 36);
        PdfWriter.getInstance(doc, out);
        doc.open();
        doc.add(new Paragraph(university == null ? "" : university, uni));
        doc.add(new Paragraph(title, big));
        if (subtitle != null) doc.add(new Paragraph(subtitle, small));
        doc.add(new Paragraph(" ", small));
        PdfPTable t = new PdfPTable(Math.max(1, header.size()));
        t.setWidthPercentage(100);
        t.setHeaderRows(1);
        for (String h : header) {
            PdfPCell c = new PdfPCell(new Phrase(h, head));
            c.setBackgroundColor(ink);
            c.setPadding(4);
            t.addCell(c);
        }
        for (List<Object> r : rows) add(t, r, cell, header.size());
        if (totals != null) add(t, totals, bold, header.size());
        if (rows.isEmpty()) {
            PdfPCell c = new PdfPCell(new Phrase("Nothing to show for this choice.", cell));
            c.setColspan(Math.max(1, header.size()));
            c.setPadding(6);
            t.addCell(c);
        }
        doc.add(t);
        doc.close();
        return out.toByteArray();
    }

    static void add(PdfPTable t, List<Object> r, Font f, int n) {
        for (int i = 0; i < n; i++) {
            Object v = i < r.size() ? r.get(i) : null;
            PdfPCell c = new PdfPCell(new Phrase(v == null ? "" : String.valueOf(v), f));
            c.setPadding(3.5f);
            if (v instanceof Number) c.setHorizontalAlignment(Element.ALIGN_RIGHT);
            t.addCell(c);
        }
    }
}
