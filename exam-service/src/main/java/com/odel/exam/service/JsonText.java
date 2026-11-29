package com.odel.exam.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.util.List;

/** The JSON kept in text columns (options, marking guides, rules, papers, row reports). */
public final class JsonText {
    public static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    private JsonText() {}

    public static String write(Object v) {
        if (v == null) return null;
        try {
            return JSON.writeValueAsString(v);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static <T> T read(String s, TypeReference<T> type, T empty) {
        if (s == null || s.isBlank()) return empty;
        try {
            return JSON.readValue(s, type);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static <T> List<T> list(String s, Class<T> type) {
        if (s == null || s.isBlank()) return List.of();
        try {
            return JSON.readValue(s, JSON.getTypeFactory().constructCollectionType(List.class, type));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
