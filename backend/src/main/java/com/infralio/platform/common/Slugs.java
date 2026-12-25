package com.infralio.platform.common;

import java.text.Normalizer;
import java.util.regex.Pattern;

public final class Slugs {
    public static final String REGEX = "^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$";
    private static final Pattern VALID = Pattern.compile(REGEX);
    private Slugs() {}

    public static boolean isValid(String s) { return s != null && VALID.matcher(s).matches(); }

    public static String from(String name) {
        String n = Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase();
        n = n.replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (n.length() > 63) n = n.substring(0, 63).replaceAll("-+$", "");
        return n;
    }
}
