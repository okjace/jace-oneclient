package com.jace.core.web;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;

/** Reads the server log (logs/latest.log) for the Console tab, a piece at a time. */
final class PanelConsole {
    private static final int FIRST_READ = 48 * 1024;
    private static final int MAX_READ = 256 * 1024;
    private static final int MAX_LINES = 1000;
    private final File log;

    PanelConsole(File log) {
        this.log = log;
    }

    /** Lines after byte position "from" (-1 = the last part of the log). */
    JsonObject read(long from) {
        JsonObject out = new JsonObject();
        JsonArray lines = new JsonArray();
        out.add("lines", lines);
        if (!log.exists()) {
            out.addProperty("next", 0);
            return out;
        }
        try (RandomAccessFile f = new RandomAccessFile(log, "r")) {
            long size = f.length();
            boolean cut = false;
            long start;
            if (from < 0 || from > size) {
                // First look, or the log started over (new day / restart): show the end.
                start = Math.max(0, size - FIRST_READ);
                cut = start > 0;
                if (from > size) out.addProperty("restarted", true);
            } else {
                start = from;
            }
            long end = Math.min(size, start + MAX_READ);
            byte[] buf = new byte[(int) (end - start)];
            f.seek(start);
            f.readFully(buf);
            // Only send whole lines; the rest comes next time.
            int last = buf.length - 1;
            while (last >= 0 && buf[last] != '\n') last--;
            long next = start + last + 1;
            String text = new String(buf, 0, Math.max(0, last + 1), StandardCharsets.UTF_8);
            String[] parts = text.split("\r?\n");
            int first = cut && parts.length > 1 ? 1 : 0;   // the first line may be half a line
            int skip = Math.max(first, parts.length - MAX_LINES);
            for (int i = skip; i < parts.length; i++) {
                if (!parts[i].isEmpty()) lines.add(parts[i].replaceAll("\u001B\\[[0-9;]*[A-Za-z]", ""));
            }
            out.addProperty("next", next);
        } catch (IOException e) {
            out.addProperty("next", 0);
            out.addProperty("error", "Couldn't read the log: " + e.getMessage());
        }
        return out;
    }
}
