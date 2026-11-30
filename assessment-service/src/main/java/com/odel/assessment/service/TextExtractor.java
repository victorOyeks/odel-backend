package com.odel.assessment.service;

import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** The plain text of an upload for the originality check: PDF (OpenPDF), DOCX (its word/document.xml) and TXT. Anything else has none. */
public final class TextExtractor {
    static final int MAX_CHARS = 200_000;

    private TextExtractor() {}

    /** The file's text, or "" when it has none we can read. */
    public static String text(String fileName, byte[] bytes) throws IOException {
        String extension = extension(fileName);
        String text = "";
        if (extension.equals("txt")) {
            text = new String(bytes, StandardCharsets.UTF_8);
        }
        if (extension.equals("docx")) {
            text = docxText(bytes);
        }
        if (extension.equals("pdf")) {
            text = pdfText(bytes);
        }
        if (text.length() > MAX_CHARS) {
            return text.substring(0, MAX_CHARS);
        }
        return text;
    }

    public static String extension(String fileName) {
        if (fileName == null) {
            return "";
        }
        int dot = fileName.lastIndexOf('.');
        if (dot < 0) {
            return "";
        }
        return fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static String pdfText(byte[] bytes) throws IOException {
        StringBuilder out = new StringBuilder();
        PdfReader reader = new PdfReader(bytes);
        try {
            PdfTextExtractor extractor = new PdfTextExtractor(reader);
            for (int page = 1; page <= reader.getNumberOfPages(); page++) {
                out.append(extractor.getTextFromPage(page)).append('\n');
                if (out.length() > MAX_CHARS) {
                    break;
                }
            }
        } finally {
            reader.close();
        }
        return out.toString();
    }

    /** A Word file is a zip; its text sits in word/document.xml between tags. */
    private static String docxText(byte[] bytes) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry = zip.getNextEntry();
            while (entry != null) {
                if (entry.getName().equals("word/document.xml")) {
                    String xml = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                    return xmlText(xml);
                }
                entry = zip.getNextEntry();
            }
        }
        return "";
    }

    static String xmlText(String xml) {
        String withBreaks = xml.replace("</w:p>", "\n").replace("<w:tab/>", " ");
        String noTags = withBreaks.replaceAll("<[^>]+>", "");
        return noTags.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&");
    }
}
