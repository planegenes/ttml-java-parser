/*
 * LyricParser (java) - a port of the C++/Qt LyricParser
 * Copyright (C) 2026  ranhengzhang
 * Portions Copyright (C) 2026  the ttml-java-parser contributors
 *
 * This library is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 3 of the License, or (at your option) any later version.
 *
 * This library is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public
 * License along with this library.  If not, see <https://www.gnu.org/licenses/>.
 */

package io.github.planegenes.lyric;

/**
 * 解析结果状态，与上游 {@code lyric::utils::Status} 一一对应。
 */
public enum Status {
    /** 成功 */
    SUCCESS,
    /** 无法解析为 DOM */
    INVALID_FORMAT,
    /** DOM 结构错误 */
    INVALID_STRUCTURE,
    /** 时间格式错误 */
    INVALID_TIME_FORMAT
}