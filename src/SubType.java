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
 * 附加行类型，与上游 {@code lyric::utils::SubType} 一一对应。
 */
public enum SubType {
    /** 音译 */
    TRANSLITERATION,
    /** 翻译 */
    TRANSLATION
}