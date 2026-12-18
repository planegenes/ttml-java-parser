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

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 毫秒精度的时间值，对应上游 {@code lyric_time/LyricTime}。
 *
 * <p>不可变；所有算术运算返回新实例。解析/格式化行为与上游逐字节一致，
 * 包括上游的已知怪癖（小数位数为 1 时按毫秒处理），详见 MIGRATION.md §6.1。</p>
 */
public final class LyricTime implements Comparable<LyricTime> {

    /** 与上游 {@code LyricTime::min()} 一致 */
    public static final LyricTime MIN = new LyricTime(0L);

    /** 与上游 {@code LyricTime::max()} 一致（5999999ms ≈ 1h39m59.999s） */
    public static final LyricTime MAX = new LyricTime(5999999L);

    private final long millis;

    public LyricTime() {
        this(0L);
    }

    public LyricTime(final long millis) {
        this.millis = millis;
    }

    public static LyricTime ofMillis(final long millis) {
        return new LyricTime(millis);
    }

    /**
     * 解析 TTML/LRC 时间戳。支持 {@code h:mm:ss.mmm}、{@code mm:ss.mmm}、{@code s.mmm}；
     * 分隔符可以是 {@code .} 或 {@code :}（两者混用也接受，与上游一致）。
     *
     * <p>移植说明：上游从字符串<b>末尾向前</b>扫描，把「数字串 + 分隔符」成对压栈，
     * 最终布局为 {@code [小数, sep, 秒, sep, 分, sep, 时]}。不要"优化"成正则 split。</p>
     */
    public static LyricTime parse(final String str) throws LyricParseException {
        if (str == null || str.isEmpty()) {
            throw new LyricParseException(Status.INVALID_TIME_FORMAT, "empty time string");
        }

        final List<String> matches = new ArrayList<>(7);
        final StringBuilder chunk = new StringBuilder();

        for (int i = str.length() - 1; i >= 0; --i) {
            final char c = str.charAt(i);
            if (c == '.' || c == ':') {
                matches.add(chunk.toString());
                matches.add(String.valueOf(c));
                chunk.setLength(0);
            } else if (Character.isDigit(c)) {
                chunk.insert(0, c);
            } else {
                throw new LyricParseException(Status.INVALID_TIME_FORMAT, "illegal char in time: " + str);
            }
        }
        matches.add(chunk.toString());

        // DELTA(安全化)：上游直接 at(2)，不足 3 段会 UB；此处显式失败
        if (matches.size() < 3) {
            throw new LyricParseException(Status.INVALID_TIME_FORMAT, "time has no seconds field: " + str);
        }

        final long hours = matches.size() > 5 ? numberOf(matches.get(6)) : 0L;
        final long minutes = matches.size() > 3 ? numberOf(matches.get(4)) : 0L;
        final long seconds = numberOf(matches.get(2));
        long milliseconds = numberOf(matches.get(0));
        if (matches.get(0).length() == 2) {
            // 厘秒格式
            milliseconds *= 10L;
        }

        return new LyricTime(hours * 3600L * 1000L
                + minutes * 60L * 1000L
                + seconds * 1000L
                + milliseconds);
    }

    /** 非抛出版本：失败返回 {@code null} */
    public static LyricTime tryParse(final String str) {
        try {
            return parse(str);
        } catch (final LyricParseException e) {
            return null;
        }
    }

    private static long numberOf(final String digits) {
        if (digits.isEmpty()) {
            return 0L;
        }
        try {
            return Long.parseLong(digits);
        } catch (final NumberFormatException e) {
            return 0L;
        }
    }

    public long millis() {
        return this.millis;
    }

    public LyricTime plus(final long deltaMillis) {
        return new LyricTime(this.millis + deltaMillis);
    }

    public LyricTime minus(final long deltaMillis) {
        return new LyricTime(this.millis - deltaMillis);
    }

    public LyricTime minus(final LyricTime other) {
        return new LyricTime(this.millis - other.millis);
    }

    public LyricTime dividedBy(final long divisor) {
        return new LyricTime(this.millis / divisor);
    }

    public LyricTime multipliedBy(final long factor) {
        return new LyricTime(this.millis * factor);
    }

    /** 绝对值（返回毫秒数），对应上游 {@code abs()} */
    public long absMillis() {
        return Math.abs(this.millis);
    }

    /** 截断到 10ms 精度，对应上游 {@code toShort()} */
    public LyricTime toShort() {
        return new LyricTime(this.millis - this.millis % 10L);
    }

    /** 默认格式：{@code toString(0, false, true)} */
    @Override
    public String toString() {
        return toString(0, false, true);
    }

    /** {@code toString(preLength, false, true)} */
    public String toString(final int preLength) {
        return toString(preLength, false, true);
    }

    /** 兼容上游 {@code toString(true, ...)} 的布尔用法 */
    public String toString(final boolean preLength, final boolean toCenti, final boolean toDot) {
        return toString(preLength ? 1 : 0, toCenti, toDot);
    }

    /**
     * 格式化输出。
     *
     * @param preLength 前置补零长度（0 = 按需省略前导零；沿用上游"非 0 即当作布尔"的语义）
     * @param toCenti   末尾输出厘秒（2 位）而非毫秒（3 位）
     * @param toDot     使用 {@code .} 分隔，否则使用 {@code :}
     */
    public String toString(final int preLength, final boolean toCenti, final boolean toDot) {
        long count = this.millis;
        final List<String> time = new ArrayList<>(7);

        time.add(0, toCenti
                ? format("%02d", count % 1000L / 10L)
                : format("%03d", count % 1000L));
        count /= 1000L;

        time.add(0, toDot ? "." : ":");

        time.add(0, format(preLength != 0 || count >= 60L ? "%02d" : "%d", count % 60L));
        count /= 60L;

        if (count != 0L || preLength != 0) {
            time.add(0, ":");
            time.add(0, format(preLength != 0 || count >= 60L ? "%02d" : "%d", count % 60L));

            if (count >= 60L || preLength > 1) {
                time.add(0, ":");
                time.add(0, format("%d", count / 60L));
            }
        }

        return String.join("", time);
    }

    private static String format(final String pattern, final long value) {
        return String.format(Locale.ROOT, pattern, value);
    }

    @Override
    public int compareTo(final LyricTime other) {
        return Long.compare(this.millis, other.millis);
    }

    public boolean equalsMillis(final long other) {
        return this.millis == other;
    }

    @Override
    public boolean equals(final Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof LyricTime other)) {
            return false;
        }
        return this.millis == other.millis;
    }

    @Override
    public int hashCode() {
        return Long.hashCode(this.millis);
    }
}