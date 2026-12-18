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

/**
 * XML 输出微助手。上游用 {@code QString::arg(R"( begin="%1")")} 拼接属性，
 * 这里集中一处转义，避免每个导出方法里重复 {@code \"}。
 */
final class Xml {

    static final String TTML_NS = "http://www.w3.org/ns/ttml";
    static final String TTM_NS = "http://www.w3.org/ns/ttml#metadata";
    static final String ITUNES_NS = "http://music.apple.com/lyric-ttml-internal";
    static final String AMLL_NS = "http://www.example.com/ns/amll";
    static final String TTS_NS = "http://www.w3.org/ns/ttml#styling";

    private Xml() {
    }

    /** 生成 {@code  name="value"}（含前导空格） */
    static String attr(final String name, final String value) {
        return " " + name + "=\"" + value + "\"";
    }

    /** 生成 {@code <name>content</name>} */
    static String element(final String name, final String content) {
        return "<" + name + ">" + content + "</" + name + ">";
    }
}