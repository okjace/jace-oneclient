package com.jace.core.web;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Builds the form a {@link PanelSection} shows. Example:
 * <pre>
 * PanelForm f = new PanelForm("Chat Filter", "Words and commands players can't use.");
 * f.group("Words", "Checked as whole words.");
 * f.list("blocked", "Blocked words", "One word per line", words);
 * f.bool("check-signs", "Check signs", null, true);
 * return f.build();
 * </pre>
 * Field types the page knows: text, textarea, number, bool, select, list, entries, info, actions.
 */
public final class PanelForm {
    private final JsonObject root = new JsonObject();
    private final JsonArray groups = new JsonArray();
    private JsonArray fields;

    public PanelForm(String title, String description) {
        root.addProperty("title", title);
        if (description != null) root.addProperty("description", description);
        root.add("groups", groups);
    }

    public PanelForm group(String title, String help) {
        JsonObject g = new JsonObject();
        g.addProperty("title", title);
        if (help != null) g.addProperty("help", help);
        fields = new JsonArray();
        g.add("fields", fields);
        groups.add(g);
        return this;
    }

    private JsonObject field(String type, String key, String label, String help) {
        if (fields == null) group("Settings", null);
        JsonObject f = new JsonObject();
        f.addProperty("type", type);
        f.addProperty("key", key);
        f.addProperty("label", label);
        if (help != null) f.addProperty("help", help);
        fields.add(f);
        return f;
    }

    public JsonObject text(String key, String label, String help, String value) {
        JsonObject f = field("text", key, label, help);
        f.addProperty("value", value == null ? "" : value);
        return f;
    }

    /** Text that may contain MiniMessage colors; the page shows a live preview. */
    public JsonObject colorText(String key, String label, String help, String value) {
        JsonObject f = text(key, label, help, value);
        f.addProperty("preview", true);
        return f;
    }

    public JsonObject textarea(String key, String label, String help, String value, boolean preview) {
        JsonObject f = field("textarea", key, label, help);
        f.addProperty("value", value == null ? "" : value);
        f.addProperty("preview", preview);
        return f;
    }

    public JsonObject number(String key, String label, String help, double value, double min, double max) {
        JsonObject f = field("number", key, label, help);
        f.addProperty("value", value);
        f.addProperty("min", min);
        f.addProperty("max", max);
        return f;
    }

    public JsonObject bool(String key, String label, String help, boolean value) {
        JsonObject f = field("bool", key, label, help);
        f.addProperty("value", value);
        return f;
    }

    public JsonObject select(String key, String label, String help, String value, Collection<String> options) {
        JsonObject f = field("select", key, label, help);
        f.addProperty("value", value == null ? "" : value);
        f.add("options", strings(options));
        return f;
    }

    /** A list of short text lines (words, commands, messages). */
    public JsonObject list(String key, String label, String help, Collection<String> value) {
        JsonObject f = field("list", key, label, help);
        f.add("value", strings(value));
        return f;
    }

    /** Read-only text. */
    public JsonObject info(String label, String text) {
        JsonObject f = field("info", "", label, null);
        f.addProperty("value", text);
        return f;
    }

    /**
     * A list of things that each have their own fields (kits, warps, rank blocks).
     * @param columns the sub-fields, made with {@link #column}
     * @param rows each row is a JsonObject of sub-field key -> value
     */
    public JsonObject entries(String key, String label, String help, List<JsonObject> columns, List<JsonObject> rows,
                              boolean canAdd, boolean canRemove, String addLabel) {
        JsonObject f = field("entries", key, label, help);
        JsonArray c = new JsonArray();
        columns.forEach(c::add);
        f.add("columns", c);
        JsonArray r = new JsonArray();
        rows.forEach(r::add);
        f.add("value", r);
        f.addProperty("canAdd", canAdd);
        f.addProperty("canRemove", canRemove);
        if (addLabel != null) f.addProperty("addLabel", addLabel);
        return f;
    }

    /** A sub-field for {@link #entries}. Types: text, number, bool, select, list, info. */
    public static JsonObject column(String type, String key, String label, Collection<String> options) {
        JsonObject f = new JsonObject();
        f.addProperty("type", type);
        f.addProperty("key", key);
        f.addProperty("label", label);
        if (options != null) f.add("options", strings(options));
        return f;
    }

    public JsonObject build() {
        return root;
    }

    public static JsonArray strings(Collection<String> values) {
        JsonArray a = new JsonArray();
        if (values != null) for (String v : values) a.add(new JsonPrimitive(v));
        return a;
    }

    // ---- helpers for reading what the page sent back

    public static String str(JsonObject o, String key, String fallback) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : fallback;
    }

    public static boolean bool(JsonObject o, String key, boolean fallback) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsBoolean() : fallback;
    }

    public static double num(JsonObject o, String key, double fallback, double min, double max) {
        JsonElement e = o.get(key);
        try {
            double v = e != null && e.isJsonPrimitive() ? e.getAsDouble() : fallback;
            return Double.isFinite(v) ? Math.max(min, Math.min(max, v)) : fallback;
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    /** Reads a list of non-blank strings, trimmed, at most {@code max}. */
    public static List<String> list(JsonObject o, String key, int max) {
        List<String> out = new ArrayList<>();
        JsonElement e = o.get(key);
        if (e == null || !e.isJsonArray()) return out;
        for (JsonElement x : e.getAsJsonArray()) {
            if (out.size() >= max) break;
            if (x.isJsonPrimitive() && !x.getAsString().isBlank()) out.add(x.getAsString().trim());
        }
        return out;
    }

    /** Reads the rows of an entries field. */
    public static List<JsonObject> rows(JsonObject o, String key, int max) {
        List<JsonObject> out = new ArrayList<>();
        JsonElement e = o.get(key);
        if (e == null || !e.isJsonArray()) return out;
        for (JsonElement x : e.getAsJsonArray()) {
            if (out.size() >= max) break;
            if (x.isJsonObject()) out.add(x.getAsJsonObject());
        }
        return out;
    }

    /**
     * Rows with buttons (and optionally a text box), for things that happen right away instead of on Save.
     * Build rows with {@link #row}, {@link #button} and {@link #input}. Pressing one calls {@link PanelSection#action}.
     */
    public JsonObject actions(String label, String help, List<JsonObject> rows, String empty) {
        JsonObject f = field("actions", null, label, help);
        f.remove("key");
        JsonArray a = new JsonArray();
        for (JsonObject r : rows) a.add(r);
        f.add("rows", a);
        if (empty != null) f.addProperty("empty", empty);
        return f;
    }

    public static JsonObject row(String title, String info) {
        JsonObject r = new JsonObject();
        r.addProperty("title", title);
        if (info != null) r.addProperty("info", info);
        r.add("buttons", new JsonArray());
        return r;
    }

    /** style: "primary", "danger" or null. confirm: question asked first, or null. */
    public static JsonObject button(JsonObject row, String action, String arg, String label, String style, String confirm) {
        JsonObject b = new JsonObject();
        b.addProperty("action", action);
        b.addProperty("arg", arg == null ? "" : arg);
        b.addProperty("label", label);
        if (style != null) b.addProperty("style", style);
        if (confirm != null) b.addProperty("confirm", confirm);
        row.getAsJsonArray("buttons").add(b);
        return row;
    }

    /** A text box whose text is sent as the arg when its button is pressed. */
    public static JsonObject input(JsonObject row, String placeholder, String action, String label) {
        JsonObject i = new JsonObject();
        i.addProperty("placeholder", placeholder);
        i.addProperty("action", action);
        i.addProperty("label", label);
        row.add("input", i);
        return row;
    }

    /** Ask the page to reload itself after this many seconds (e.g. while a download runs). */
    public PanelForm refresh(int seconds) {
        root.addProperty("refresh", seconds);
        return this;
    }
}
