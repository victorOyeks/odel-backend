package com.odel.exam.service;

import com.odel.common.ApiException;
import com.odel.common.files.Csv;
import org.springframework.http.HttpStatus;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Reads a spreadsheet as rows of cells: CSV (UTF-8, quoted cells) or Excel .xlsx (the first sheet; shared and inline strings, numbers,
 * booleans). Row numbers are the spreadsheet's (the header is row 1); empty rows keep their place. No library: an .xlsx is a zip of XML.
 */
public final class SheetReader {
    private SheetReader() {}

    public static final int MAX_ROWS = 5_000;

    public static List<List<String>> read(String fileName, byte[] bytes) {
        boolean xlsx = fileName != null && fileName.toLowerCase(Locale.ROOT).endsWith(".xlsx")
                || bytes.length > 4 && bytes[0] == 'P' && bytes[1] == 'K' && bytes[2] == 3 && bytes[3] == 4;
        return xlsx ? xlsx(bytes) : Csv.parse(bytes);
    }

    public static List<List<String>> xlsx(byte[] bytes) {
        Map<String, byte[]> parts = new HashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry e;
            long total = 0;
            while ((e = zip.getNextEntry()) != null) {
                String name = e.getName();
                if (!name.equals("xl/sharedStrings.xml") && !name.equals("xl/workbook.xml") && !name.equals("xl/_rels/workbook.xml.rels")
                        && !name.startsWith("xl/worksheets/sheet")) continue;
                byte[] data = readLimited(zip, 50_000_000 - total);
                total += data.length;
                parts.put(name, data);
            }
        } catch (ApiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw unreadable();
        }
        String sheet = firstSheet(parts);
        if (sheet == null || !parts.containsKey(sheet)) throw unreadable();
        List<String> shared = sharedStrings(parts.get("xl/sharedStrings.xml"));
        Document doc = parse(parts.get(sheet));
        NodeList rows = doc.getElementsByTagNameNS("*", "row");
        List<List<String>> out = new ArrayList<>();
        for (int i = 0; i < rows.getLength(); i++) {
            Element row = (Element) rows.item(i);
            int r = parseInt(row.getAttribute("r"), out.size() + 1);
            if (r > MAX_ROWS + 1) break;
            while (out.size() < r - 1) out.add(new ArrayList<>());
            List<String> cells = new ArrayList<>();
            NodeList cs = row.getElementsByTagNameNS("*", "c");
            for (int j = 0; j < cs.getLength(); j++) {
                Element c = (Element) cs.item(j);
                int col = column(c.getAttribute("r"), cells.size());
                while (cells.size() < col) cells.add("");
                cells.add(value(c, shared));
            }
            out.add(cells);
        }
        while (!out.isEmpty() && out.get(out.size() - 1).stream().allMatch(String::isBlank)) out.remove(out.size() - 1);
        return out;
    }

    private static String value(Element c, List<String> shared) {
        String t = c.getAttribute("t");
        if ("inlineStr".equals(t)) return text(c, "t");
        String v = text(c, "v");
        if (v == null) return "";
        if ("s".equals(t)) {
            int i = parseInt(v, -1);
            return i >= 0 && i < shared.size() ? shared.get(i) : "";
        }
        if ("b".equals(t)) return "1".equals(v) ? "TRUE" : "FALSE";
        if (t.isEmpty() || "n".equals(t)) {
            // 58.0 → "58"; keep decimals as written otherwise.
            try {
                double d = Double.parseDouble(v);
                if (d == Math.rint(d) && Math.abs(d) < 1e15) return Long.toString((long) d);
                return v;
            } catch (NumberFormatException e) {
                return v;
            }
        }
        return v;
    }

    private static String text(Element c, String tag) {
        NodeList l = c.getElementsByTagNameNS("*", tag);
        if (l.getLength() == 0) return null;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < l.getLength(); i++) sb.append(l.item(i).getTextContent());
        return sb.toString();
    }

    private static List<String> sharedStrings(byte[] xml) {
        if (xml == null) return List.of();
        Document doc = parse(xml);
        NodeList si = doc.getElementsByTagNameNS("*", "si");
        List<String> out = new ArrayList<>(si.getLength());
        for (int i = 0; i < si.getLength(); i++) {
            Element e = (Element) si.item(i);
            NodeList ts = e.getElementsByTagNameNS("*", "t");
            StringBuilder sb = new StringBuilder();
            for (int j = 0; j < ts.getLength(); j++) {
                Node p = ts.item(j).getParentNode();
                // Skip phonetic runs (rPh); keep plain and rich-text runs.
                if (p != null && "rPh".equals(p.getLocalName())) continue;
                sb.append(ts.item(j).getTextContent());
            }
            out.add(sb.toString());
        }
        return out;
    }

    /** The first sheet in the workbook's order, through its relationship; else sheet1.xml. */
    private static String firstSheet(Map<String, byte[]> parts) {
        try {
            if (parts.containsKey("xl/workbook.xml") && parts.containsKey("xl/_rels/workbook.xml.rels")) {
                Element sheet = (Element) parse(parts.get("xl/workbook.xml")).getElementsByTagNameNS("*", "sheet").item(0);
                if (sheet != null) {
                    String rid = sheet.getAttributeNS("http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id");
                    NodeList rels = parse(parts.get("xl/_rels/workbook.xml.rels")).getElementsByTagNameNS("*", "Relationship");
                    for (int i = 0; i < rels.getLength(); i++) {
                        Element r = (Element) rels.item(i);
                        if (r.getAttribute("Id").equals(rid)) {
                            String target = r.getAttribute("Target");
                            if (target.startsWith("/")) return target.substring(1);
                            return "xl/" + target;
                        }
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // fall back to sheet1
        }
        return parts.keySet().stream().filter(k -> k.startsWith("xl/worksheets/sheet")).sorted().findFirst().orElse(null);
    }

    private static Document parse(byte[] xml) {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(true);
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setXIncludeAware(false);
            f.setExpandEntityReferences(false);
            DocumentBuilder b = f.newDocumentBuilder();
            return b.parse(new ByteArrayInputStream(xml));
        } catch (Exception e) {
            throw unreadable();
        }
    }

    /** "C7" → 2 (0-based); a cell without a reference follows the previous one. */
    static int column(String ref, int next) {
        if (ref == null || ref.isEmpty()) return next;
        int col = 0, i = 0;
        while (i < ref.length() && Character.isLetter(ref.charAt(i))) {
            col = col * 26 + (Character.toUpperCase(ref.charAt(i)) - 'A' + 1);
            i++;
        }
        return col == 0 ? next : col - 1;
    }

    private static int parseInt(String s, int dflt) {
        try {
            return Integer.parseInt(s.trim());
        } catch (RuntimeException e) {
            return dflt;
        }
    }

    private static byte[] readLimited(InputStream in, long max) throws java.io.IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            if (out.size() > max) throw new ApiException(HttpStatus.BAD_REQUEST, "file_too_large", "The file is too large. Split it into smaller files.");
        }
        return out.toByteArray();
    }

    private static ApiException unreadable() {
        return new ApiException(HttpStatus.BAD_REQUEST, "unreadable", "We could not read this file. Save it as .xlsx or CSV (UTF-8) and upload it again.");
    }
}
