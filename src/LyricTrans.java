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
 * 附加行内容，对应上游
 * {@code std::variant<std::pair<QString, std::shared_ptr<QString>>, LyricLine, QString>}。
 *
 * <p>后果：上游 5 个导出文件里重复的 {@code get_if} 分支链被收敛成 {@link #displayText()}。</p>
 */
public sealed interface LyricTrans {

    /** 逐行译文（{@code text}）+ 可选的背景行译文（{@code bgText}，可为 null） */
    record LineText(String text, String bgText) implements LyricTrans {
    }

    /** 逐字译文/音译：一条挂满音节的行 */
    record SyllableLine(LyricLine line) implements LyricTrans {
    }

    /** 纯字符串 */
    record Plain(String text) implements LyricTrans {
    }

    /** 取"主文本"（对应各处 {@code get_if}(QString / pair.first / line->toTXT()) 的并集） */
    default String displayText() {
        if (this instanceof final LineText lineText) {
            return lineText.text() == null ? "" : lineText.text();
        }
        if (this instanceof final SyllableLine syllableLine) {
            return syllableLine.line().toTxt();
        }
        final String text = ((Plain) this).text();
        return text == null ? "" : text;
    }

    /** 背景行译文；仅 {@link LineText} 有这个分量 */
    default String bgText() {
        return this instanceof final LineText lineText ? lineText.bgText() : null;
    }
}