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

import java.util.regex.Pattern;

/**
 * TTML 压缩（去掉无意义的空白/换行，把无时间跨度的 span 拆平），对应上游
 * {@code utils::easyCompress / compressTtml}。
 *
 * <p>注意：{@link LyricObject#fromTtml(String)} <b>不</b>负责压缩，这与上游一致；
 * 一般场景请直接用 {@link LyricObject#parse(String)}。</p>
 */
public final class TtmlCompressor {

    /** {@code [\n\r]+\s*} */
    private static final Pattern NEWLINES = Pattern.compile("[\\n\\r]+\\s*");

    /** V1：只有单个空白字符的 span */
    private static final Pattern SPACE_SPAN = Pattern.compile("<span[^>]*>([\\s　])</span>");

    /** V1：span 边界两侧的多余空白 */
    private static final Pattern SPAN_SPACE = Pattern.compile("([\\s　])+</span>([\\s　])+");

    /** V1：begin 与 end 完全相同的 span（无时间跨度，直接拆平） */
    private static final Pattern SAME_TIME =
            Pattern.compile("<span[^>]+begin=\"([^\"]+)\"[^>]+end=\"\\1\"[^>]*>(.*?)</span>");

    private TtmlCompressor() {
    }

    /** 对应上游 {@code easyCompress}：折叠空标签写法 + 删除换行及其后缩进 */
    public static String easyCompress(final String text) {
        if (text == null) {
            return "";
        }
        return NEWLINES.matcher(text.strip()
                        .replace("\" />", "\"/>")
                        .replace("\" >", "\">")
                        .replace("< ", "<"))
                .replaceAll("");
    }

    /**
     * 对应上游 {@code compressTtml}。含 {@code iTunesMetadata} 时走"解析再序列化"（V2），
     * 否则走正则压缩（V1）。
     */
    public static String compressTtml(final String ttml) throws LyricParseException {
        String text = easyCompress(ttml);

        if (text.contains("iTunesMetadata")) {
            text = LyricObject.fromTtml(text).toTtml();
        } else {
            text = SPACE_SPAN.matcher(text).replaceAll("$1");
            text = SPAN_SPACE.matcher(text).replaceAll("</span>$2");
            text = SAME_TIME.matcher(text).replaceAll("$2");
        }

        return text.strip()
                .replace("\" />", "\"/>")
                .replace("\" >", "\">")
                .replace("< ", "<");
    }
}