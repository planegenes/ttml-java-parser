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
 * ASS 导出的运行时参数。
 *
 * <p>上游用 {@code QGuiApplication::primaryScreen()->size()} 取 {@code PlayResX/PlayResY}
 * （以致同一份 TTML 在不同机器上导出不同结果）。本移植把它参数化，默认 1920×1080，
 * 与上游"无屏幕时"的兜底值一致。</p>
 */
public record AssOptions(int playResX, int playResY) {

    /** 上游兜底值（无可用屏幕时） */
    public static final AssOptions DEFAULT = new AssOptions(1920, 1080);

    public AssOptions() {
        this(DEFAULT.playResX, DEFAULT.playResY);
    }

    public static AssOptions of(final int playResX, final int playResY) {
        return new AssOptions(playResX, playResY);
    }
}