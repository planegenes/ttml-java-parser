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

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Objects;

/**
 * 零依赖断言集（不引入 JUnit）。失败不抛异常，只累计计数并打印 diff，由 {@link TestRunner} 统一退出。
 */
final class Assert {

    static int passed;
    static int failed;
    static int todo;

    private Assert() {
    }

    static void eq(final Object expected, final Object actual, final String label) {
        if (Objects.equals(expected, actual)) {
            ++passed;
            return;
        }
        ++failed;
        System.out.println("  [FAIL] " + label);
        if (expected instanceof final String e && actual instanceof final String a) {
            printDiff(e, a);
        } else {
            System.out.println("    expected: " + expected);
            System.out.println("    actual  : " + actual);
        }
    }

    static void notNull(final Object actual, final String label) {
        if (actual != null) {
            ++passed;
            return;
        }
        ++failed;
        System.out.println("  [FAIL] " + label + " (期望非 null)");
    }

    static void isTrue(final boolean condition, final String label) {
        if (condition) {
            ++passed;
            return;
        }
        ++failed;
        System.out.println("  [FAIL] " + label);
    }

    static void fail(final String label, final String detail) {
        ++failed;
        System.out.println("  [FAIL] " + label + ": " + detail);
    }

    /** 尚未实现的导出器：记为待办，不计入失败（参考输出已就位，实现后自动转为对比） */
    static void todo(final String label, final String detail) {
        ++todo;
        System.out.println("  [todo] " + label + ": " + detail);
    }

    /** 剥掉 UTF-8 BOM（.ass 等参考文件由外部工具生成，可能带 BOM） */
    private static String stripBom(final String text) {
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }

    /** 与 golden 文件逐字节比较（行级 diff 便于定位） */
    static void golden(final File goldenFile, final String actual, final String label) {
        golden(goldenFile, actual, label, java.util.function.UnaryOperator.identity());
    }

    /** 带归一化器的 golden 比对：两侧都先过 normalizer（用于 Aegisub 另存的 ASS 等） */
    static void golden(final File goldenFile, final String actual, final String label,
                       final java.util.function.UnaryOperator<String> normalizer) {
        final String expected;
        try {
            expected = normalizer.apply(stripBom(Files.readString(goldenFile.toPath(), StandardCharsets.UTF_8)
                    .replace("\r\n", "\n").strip()));
        } catch (final IOException e) {
            fail(label, "读取 golden 失败: " + e);
            return;
        }
        eq(expected, normalizer.apply(actual == null ? "" : stripBom(actual.replace("\r\n", "\n").strip())),
                label + " 对比 " + goldenFile.getName());
    }

    private static void printDiff(final String expected, final String actual) {
        final String[] expLines = expected.split("\n", -1);
        final String[] actLines = actual.split("\n", -1);
        final int max = Math.max(expLines.length, actLines.length);

        for (int i = 0; i < max; ++i) {
            final String exp = i < expLines.length ? expLines[i] : "<缺失>";
            final String act = i < actLines.length ? actLines[i] : "<缺失>";
            if (exp.equals(act)) {
                continue;
            }
            System.out.println("    首个差异 @ 行 " + (i + 1) + " (长度 exp=" + expected.length()
                    + ", act=" + actual.length() + ")");
            System.out.println("      expected: " + clip(exp));
            System.out.println("      actual  : " + clip(act));
            System.out.println("      " + marker(exp, act));
            return;
        }
        System.out.println("    (内容一致，但首尾空白或长度不同)");
    }

    private static String marker(final String exp, final String act) {
        final int limit = Math.min(exp.length(), act.length());
        for (int i = 0; i < limit; ++i) {
            if (exp.charAt(i) != act.charAt(i)) {
                return " ".repeat(16 + i) + "^ 第 " + (i + 1) + " 个字符不同";
            }
        }
        return " ".repeat(16 + limit) + "^ 从这里开始长度不同";
    }

    private static String clip(final String text) {
        return text.length() <= 240 ? text : text.substring(0, 240) + "…(" + text.length() + " chars)";
    }
}