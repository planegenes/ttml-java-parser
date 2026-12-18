/*
 * LyricParser (java) - a port of the C++/Qt LyricParser
 * Copyright (C) 2026  ranhengzhang
 * Portions Copyright (C) 2026  the ttml-java-parser contributors
 *
 * This library is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 3 of the License, or (at your option) any later version.
 */

package io.github.planegenes.lyric;

import java.util.Comparator;
import java.util.regex.Pattern;

/**
 * 文本工具，对应上游 {@code utils/utils.cpp} 中的纯函数部分。
 */
public final class TextUtils {

    /** 只匹配"纯标点"（且不含 {@code &} 与全角 {@code ＆}） */
    private static final Pattern PUNCTUATION = Pattern.compile("^((?!&|＆)\\p{P})+$");

    /** key 排序：先比长度，再比字典序（{@code L1, L2, ..., L10} 顺序才对） */
    public static final Comparator<String> BY_LENGTH_THEN_NATURAL =
            (a, b) -> a.length() != b.length() ? Integer.compare(a.length(), b.length()) : a.compareTo(b);

    private TextUtils() {
    }

    /** 与上游一致：只转义 {@code & < > " '}，不做二次转义 */
    public static String toHtmlEscaped(final String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        final StringBuilder out = new StringBuilder(text.length() + 16);
        for (int i = 0; i < text.length(); ++i) {
            final char c = text.charAt(i);
            switch (c) {
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '&' -> out.append("&amp;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&apos;");
                default -> out.append(c);
            }
        }
        return out.toString();
    }

    /** 去掉首尾各一个圆括号（半角/全角均可）。返回新串，不修改入参。 */
    public static String normalizeBrackets(final String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        int from = 0;
        int to = text.length();
        final char first = text.charAt(from);
        if (first == '(' || first == '（') {
            ++from;
        }
        if (to > from) {
            final char last = text.charAt(to - 1);
            if (last == ')' || last == '）') {
                --to;
            }
        }
        return text.substring(from, to);
    }

    /** 就地去掉行内首个与末个音节的圆括号（对应上游对 {@code LyricLine&} 的重载） */
    static void normalizeBrackets(final LyricLine line) {
        final LyricSyl first = line.firstSyl();
        if (first != null) {
            first.setText(normalizeBrackets(first.getText()));
        }
        final LyricSyl last = line.lastSyl();
        if (last != null) {
            last.setText(normalizeBrackets(last.getText()));
        }
    }

    /** 是否纯标点（空白串不算） */
    public static boolean isSymbol(final String text) {
        if (text == null) {
            return false;
        }
        final String trimmed = text.strip();
        if (trimmed.isEmpty()) {
            return false;
        }
        return PUNCTUATION.matcher(trimmed).matches();
    }
}