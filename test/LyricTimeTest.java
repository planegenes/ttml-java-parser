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
 * {@link LyricTime} 的表驱动测试：解析、格式化、算术。
 *
 * <p>其中 {@code "1.5" -> 1005ms} 与 {@code "0.5" -> 5ms} 是上游的已知怪癖（1 位小数被当成毫秒），
 * 这里显式锁定，避免日后被"顺手修好"而破坏与 C++ 版的逐字节一致。</p>
 */
final class LyricTimeTest {

    private LyricTimeTest() {
    }

    static void run() {
        System.out.println("== LyricTime ==");

        // region 解析
        parseIs("00:01.500", 1500L);
        parseIs("00:01.50", 1500L);              // 厘秒
        parseIs("1:02.500", 62500L);
        parseIs("1:02:03.456", 3723456L);
        parseIs("0:000", 0L);
        parseIs("9:59:59:999", 35999999L);       // 背景行兜底常量用的就是这个字面值
        parseIs("1.5", 1005L);                   // 上游怪癖：1 位小数按毫秒
        parseIs("0.5", 5L);                      // 同上（应为 500ms）

        parseFails("");
        parseFails("abc");
        parseFails("00:01.5x");
        parseFails("12");                        // 上游此处 UB，Java 侧显式失败
        // endregion

        // region 格式化
        formatIs(new LyricTime(0L), "0.000");
        formatIs(new LyricTime(1500L), "1.500");
        formatIs(new LyricTime(61500L), "1:01.500");
        formatIs(new LyricTime(3723456L), "1:02:03.456");
        formatIs(new LyricTime(61499L), "01:01.499", 1);          // preLength=1 → mm:ss.mmm
        formatIs(new LyricTime(3723456L), "1:02:03.45", 2, true); // ASS: h:mm:ss.cc
        // endregion

        // region 算术
        Assert.eq(1000L, new LyricTime(3000L).minus(new LyricTime(2000L)).millis(), "LyricTime.minus(other)");
        Assert.eq(150L, new LyricTime(-150L).absMillis(), "LyricTime.absMillis");
        Assert.eq(1230L, new LyricTime(1234L).toShort().millis(), "LyricTime.toShort");
        Assert.isTrue(LyricTime.MAX.compareTo(LyricTime.MIN) > 0, "LyricTime.compareTo");
        Assert.eq(new LyricTime(1500L), LyricTime.tryParse("00:01.500"), "LyricTime.tryParse 成功");
        Assert.eq(null, LyricTime.tryParse("oops"), "LyricTime.tryParse 失败返回 null");
        // endregion
    }

    private static void parseIs(final String text, final long expectedMillis) {
        try {
            Assert.eq(expectedMillis, LyricTime.parse(text).millis(), "parse(" + text + ")");
        } catch (final LyricParseException e) {
            Assert.fail("parse(" + text + ")", "不应抛异常: " + e);
        }
    }

    private static void parseFails(final String text) {
        try {
            LyricTime.parse(text);
            Assert.fail("parse(" + text + ")", "应当失败但成功了");
        } catch (final LyricParseException e) {
            Assert.eq(Status.INVALID_TIME_FORMAT, e.getStatus(), "parse(" + text + ") 失败状态");
        }
    }

    private static void formatIs(final LyricTime time, final String expected) {
        Assert.eq(expected, time.toString(), "toString(" + time.millis() + ")");
    }

    private static void formatIs(final LyricTime time, final String expected, final int preLength) {
        Assert.eq(expected, time.toString(preLength), "toString(" + time.millis() + ", " + preLength + ")");
    }

    private static void formatIs(final LyricTime time, final String expected,
                                 final int preLength, final boolean toCenti) {
        Assert.eq(expected, time.toString(preLength, toCenti, true),
                "toString(" + time.millis() + ", " + preLength + ", " + toCenti + ")");
    }
}