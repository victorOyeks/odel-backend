package com.odel.exam.service;

import java.util.List;
import java.util.UUID;

/** The small values kept as JSON: options, marking-guide points, draw rules and a paper's items. */
public final class Model {
    private Model() {}

    /** An option of an objective question; ids (o1, o2, …) are stable and never reused in a question. */
    public record Option(String id, String text, boolean correct) {}

    public record GuidePoint(String point, double marks) {}

    /** Section A: how many easy, medium and hard objective questions of a topic (optionally of one type) each student gets. */
    public record Rule(UUID topicId, String type, int easy, int medium, int hard) {
        public int total() {
            return easy + medium + hard;
        }
    }

    /** One question on a candidate's paper: question id, number on the paper, section, option ids in this candidate's order. */
    public record PaperItem(UUID q, int n, String s, List<String> o) {}

    /** An answer as cbt-service hands it over. */
    public record Answer(UUID questionId, List<String> optionIds, String text) {}
}
