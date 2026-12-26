package dev.jobagent.boss;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.regex.Pattern;

/** Display names from the job itself, independent of recruiter classification. */
final class BossRecruiter {
    private BossRecruiter() {}

    private static final Pattern DISPLAY_NAME = Pattern.compile("[\\p{L}][\\p{L} .’'\\-]{0,39}");
    private static final Pattern PLACEHOLDER = Pattern.compile(
        "(?i)HR|BOSS|招聘者|招聘人|招聘经理|招聘专员|人事|未披露|未知|.*(?:在线|活跃|沟通|登录|查看).*");

    static String validate(String value, JsonNode job) {
        String name = value.strip();
        if (!DISPLAY_NAME.matcher(name).matches() || PLACEHOLDER.matcher(name).matches()) return "";
        for (String field : new String[]{"company", "title", "location", "education", "experience"}) {
            if (name.equals(job.path(field).asText("").strip())) return "";
        }
        return name;
    }

    // Older Chrome summaries have a distinct "display name · role" row
    // directly between the education and location fields. Never scan the JD.
    static String fromSummary(JsonNode job) {
        if (job.hasNonNull("origin")) return "";
        String location = job.path("location").asText("").strip();
        String text = job.path("text").asText("");
        String description = job.path("description").asText("");
        if (location.isEmpty()) return "";
        if (job.path("full_description").asBoolean()) {
            if (description.isBlank() || !text.endsWith("\n" + description)) return "";
            text = text.substring(0, text.length() - description.length());
        }
        var rows = text.lines().map(String::strip).filter(s -> !s.isEmpty()).limit(7).toList();
        if (rows.size() != 6 || !rows.get(5).startsWith(location)) return "";
        String education = job.path("education").asText("").strip();
        if (!education.isEmpty() && !rows.get(3).contains(education)) return "";
        String row = rows.get(4);
        int separator = row.indexOf('·');
        if (separator < 1 || row.substring(separator + 1).isBlank()) return "";
        return validate(row.substring(0, separator), job);
    }

    static void applyDetail(ObjectNode capture, JsonNode detail) {
        String name = validate(detail.path("hrName").asText(""), capture);
        if (!name.isEmpty()) capture.put("hrName", name);
    }

    static void merge(ObjectNode capture, JsonNode incoming, JsonNode previous) {
        String name = validate(incoming.path("hrName").asText(""), capture);
        if (name.isEmpty()) name = fromSummary(incoming);
        if (name.isEmpty() && previous != null) name = validate(previous.path("hrName").asText(""), capture);
        if (name.isEmpty()) capture.remove("hrName");
        else capture.put("hrName", name);
    }
}
