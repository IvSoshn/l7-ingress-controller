package ru.vsu.common.config;

/**
 * Exactly one of {@code exact}, {@code prefix} or {@code regex} must be set.
 */
public class PathMatch {
    private String exact;
    private String prefix;
    private String regex;

    public String getExact() {
        return exact;
    }

    public void setExact(String exact) {
        this.exact = exact;
    }

    public String getPrefix() {
        return prefix;
    }

    public void setPrefix(String prefix) {
        this.prefix = prefix;
    }

    public String getRegex() {
        return regex;
    }

    public void setRegex(String regex) {
        this.regex = regex;
    }
}
