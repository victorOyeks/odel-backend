package com.odel.centre.service;

import com.lowagie.text.*;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.util.List;

/** A landscape A4 PDF with a title, a sub-title and a table (student lists, registers). */
public final class TablePdf {
    private TablePdf() {}

    public static byte[] table(String title, String subtitle, List<String> header, List<List<Object>> rows, String colour) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document doc = new Document(PageSize.A4.rotate(), 28, 28, 28, 28);
        PdfWriter.getInstance(doc, out);
        doc.open();
        Color brand = parse(colour);
        Font h = new Font(Font.HELVETICA, 15, Font.BOLD, brand);
        Font sub = new Font(Font.HELVETICA, 9, Font.NORMAL, new Color(90, 90, 100));
        Font th = new Font(Font.HELVETICA, 8, Font.BOLD, Color.WHITE);
        Font td = new Font(Font.HELVETICA, 8, Font.NORMAL, Color.BLACK);
        doc.add(new Paragraph(title, h));
        if (subtitle != null) doc.add(new Paragraph(subtitle, sub));
        doc.add(new Paragraph(" ", sub));
        PdfPTable t = new PdfPTable(header.size());
        t.setWidthPercentage(100);
        t.setHeaderRows(1);
        for (String c : header) {
            PdfPCell cell = new PdfPCell(new Phrase(c, th));
            cell.setBackgroundColor(brand);
            cell.setPadding(4);
            t.addCell(cell);
        }
        boolean shade = false;
        for (List<Object> r : rows) {
            for (Object v : r) {
                PdfPCell cell = new PdfPCell(new Phrase(v == null ? "" : String.valueOf(v), td));
                cell.setPadding(3);
                if (shade) cell.setBackgroundColor(new Color(245, 245, 248));
                t.addCell(cell);
            }
            shade = !shade;
        }
        if (rows.isEmpty()) {
            PdfPCell cell = new PdfPCell(new Phrase("Nothing to show.", td));
            cell.setColspan(header.size());
            t.addCell(cell);
        }
        doc.add(t);
        doc.close();
        return out.toByteArray();
    }

    private static Color parse(String hex) {
        try {
            return Color.decode(hex == null ? "#1A2368" : hex);
        } catch (RuntimeException e) {
            return new Color(0x1A, 0x23, 0x68);
        }
    }
}
