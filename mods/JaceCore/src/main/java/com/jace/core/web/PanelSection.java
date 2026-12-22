package com.jace.core.web;

import com.google.gson.JsonObject;

/**
 * A page in the Jace web panel (opened with /rank editor or /panel). Any Jace plugin can add one with
 * {@code JaceCore.get().webEditor().register(section)}. The page is drawn from the form returned by
 * {@link #describe()}, so plugins don't need their own HTML. Build the form with {@link PanelForm}.
 */
public interface PanelSection {
    /** Short id used in the address, e.g. "filter". Letters, numbers and - only. */
    String id();

    /** Name shown in the panel's top bar, e.g. "Chat Filter". */
    String title();

    /** Permission needed to see and change this page (the owner rank can always). */
    String permission();

    /** The form with current values. Called on the main server thread. */
    JsonObject describe();

    /**
     * Saves the values the page sent back (field key -> value). Called on the main server thread.
     * @return null when saved, or a message saying what's wrong (nothing is saved then).
     */
    String save(JsonObject values);

    /**
     * A button on the page was pressed (see {@link PanelForm#actions}). Called on the main server thread.
     * @return null or {@link WebEditor#ok()} (optionally with a "message"), or {@link WebEditor#error(String)}.
     *         The page is redrawn from {@link #describe()} afterwards.
     */
    default JsonObject action(WebEditor.Session session, String action, String arg) {
        return WebEditor.error("This page has no buttons.");
    }
}
