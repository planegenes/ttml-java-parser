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
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * 文件 IO 驱动的往返 / 参考输出对比测试。
 *
 * <pre>
 * &lt;base&gt;/input/&lt;sub&gt;/name.ttml            输入（多份；空文件或含 TODO 的占位文件跳过）
 * &lt;base&gt;/expected/&lt;sub&gt;/name.&lt;suffix&gt;     参考输出（可选，后缀见 {@link ReferenceFormat}）
 * &lt;base&gt;/actual/&lt;sub&gt;/name.&lt;suffix&gt;       本次实际输出（每次覆盖，已 gitignore）
 * </pre>
 *
 * <p><b>参考映射是双向的</b>：</p>
 * <ul>
 *   <li>正向：每个输入 × {@link ReferenceFormat#ALL} 里<b>已实现</b>的格式 → 产出并写 {@code actual/}，
 *       若对应参考文件存在则逐字节对比；</li>
 *   <li>反向：参考目录里出现<b>未实现</b>格式的文件 → 直接报错（而不是静默跳过）；
 *       出现<b>映射不到</b>任何输入+后缀的文件 → 也报错，提示检查命名约定。</li>
 * </ul>
 *
 * <p>错误路径用文件名标记，不比对内容：{@code <name>.invalid-format.ttml} /
 * {@code <name>.invalid-structure.ttml} / {@code <name>.invalid-time.ttml}。</p>
 */
final class FileRoundTripTest {

    private static final String PLACEHOLDER_MARK = "TODO";

    /** 文件名标记 -> 期望的失败状态（用文件名约定错误路径，依然走文件 IO） */
    private static final Map<String, Status> EXPECT_FAIL = Map.of(
            ".invalid-format.", Status.INVALID_FORMAT,
            ".invalid-structure.", Status.INVALID_STRUCTURE,
            ".invalid-time.", Status.INVALID_TIME_FORMAT);

    private static final String INPUT = "input";
    private static final String EXPECTED = "expected";
    private static final String ACTUAL = "actual";
    private static final String INPUT_EXT = ".ttml";

    private FileRoundTripTest() {
    }

    static void run(final File baseDir) {
        final File inputDir = new File(baseDir, INPUT);
        final File expectedDir = new File(baseDir, EXPECTED);
        final File actualDir = new File(baseDir, ACTUAL);

        System.out.println("== 文件往返 / 参考输出对比（" + baseDir.getPath() + "） ==");
        System.out.println("   输入 " + INPUT + "/ · 参考 " + EXPECTED + "/ · 实际 " + ACTUAL + "/");
        printFormatInventory();

        if (!inputDir.isDirectory()) {
            Assert.fail(INPUT, "输入目录不存在: " + inputDir.getAbsolutePath());
            return;
        }

        final List<Path> inputs = listInputs(inputDir.toPath());
        if (inputs.isEmpty()) {
            System.out.println("  [skip] " + INPUT + "/ 下没有 " + INPUT_EXT + " 样本");
            return;
        }

        if (!actualDir.isDirectory() && !actualDir.mkdirs()) {
            Assert.fail(ACTUAL, "无法创建输出目录: " + actualDir.getAbsolutePath());
            return;
        }

        int handled = 0;
        int skipped = 0;
        int written = 0;
        final Map<String, Integer> compared = new LinkedHashMap<>();
        final Set<String> mappedExpected = new LinkedHashSet<>();

        for (final Path inputPath : inputs) {
            final String relPath = relativize(inputDir.toPath(), inputPath);
            final String fileName = inputPath.getFileName().toString();

            final String raw;
            try {
                raw = Files.readString(inputPath, StandardCharsets.UTF_8);
            } catch (final IOException e) {
                Assert.fail(relPath, "读取失败: " + e);
                continue;
            }

            if (raw.isBlank() || raw.contains(PLACEHOLDER_MARK)) {
                System.out.println("  [skip] " + relPath + "（占位文件，等待补内容）");
                ++skipped;
                continue;
            }

            final Status expectedFailure = expectFailStatus(fileName);
            if (expectedFailure != null) {
                assertFails(relPath, raw, expectedFailure);
                ++handled;
                continue;
            }

            ++handled;

            final LyricObject lyric;
            try {
                lyric = LyricObject.parse(raw);
            } catch (final LyricParseException e) {
                Assert.fail(relPath, "解析失败: " + e);
                continue;
            }

            final String stem = ReferenceFormat.stemOf(relPath);

            for (final ReferenceFormat format : ReferenceFormat.ALL) {
                final String outRel = format.fileName(stem);
                final Path expectedPath = expectedDir.toPath().resolve(outRel);
                final boolean hasExpected = Files.isRegularFile(expectedPath);

                if (!format.implemented()) {
                    if (hasExpected) {
                        mappedExpected.add(outRel);
                        Assert.todo(outRel, "参考输出已就位，导出器尚未实现（" + format.from + "）");
                    }
                    continue;
                }

                final String text;
                try {
                    text = format.export(lyric);
                } catch (final Exception e) {
                    Assert.fail(outRel, "导出失败: " + e);
                    continue;
                }

                writeFile(actualDir.toPath().resolve(outRel), text, outRel);
                ++written;

                if (hasExpected) {
                    mappedExpected.add(outRel);
                    Assert.golden(expectedPath.toFile(), text, outRel + "：" + format.label() + " 对比参考", format::normalize);
                    compared.merge(format.label(), 1, Integer::sum);
                }
            }

            // TTML 专属自洽检查（不依赖参考输出）
            final String ttml = lyric.toTtml();
            Assert.eq(ttml, lyric.toTtml(), relPath + "：toTtml 幂等");
            try {
                Assert.eq(ttml, LyricObject.fromTtml(ttml).toTtml(), relPath + "：重新解析后再次导出不变");
            } catch (final LyricParseException e) {
                Assert.fail(relPath, "重新解析失败: " + e);
            }

            System.out.println("  [done] " + relPath + "  " + lyric);
        }

        reportUnmappedExpected(expectedDir, mappedExpected, inputs.size());

        System.out.println("  输入 " + inputs.size() + " 个：处理 " + handled + "，跳过占位 " + skipped
                + "；写出实际输出 " + written + " 份");
        System.out.println("  参考对比：" + (compared.isEmpty() ? "无" : describe(compared))
                + (Assert.todo > 0 ? "；待实现导出 " + Assert.todo + " 份参考输出" : ""));
        if (compared.isEmpty() && handled > 0) {
            System.out.println("  提示：把 " + ACTUAL + "/ 下的结果复制到 " + EXPECTED
                    + "/（保持文件名一致）即可建立回归基线");
        }
    }

    private static void printFormatInventory() {
        final List<String> done = new ArrayList<>();
        final List<String> todo = new ArrayList<>();
        for (final ReferenceFormat format : ReferenceFormat.ALL) {
            (format.implemented() ? done : todo).add(format.label());
        }
        System.out.println("   已实现导出：" + String.join(" ", done));
        System.out.println("   待实现导出：" + String.join(" ", todo));
    }

    /** 参考目录里出现映射不到任何"输入 × 已登记后缀"的文件，多半是命名跑偏了 */
    private static void reportUnmappedExpected(final File expectedDir, final Set<String> mapped, final int inputCount) {
        if (!expectedDir.isDirectory()) {
            return;
        }

        final List<Path> files;
        try (Stream<Path> walk = Files.walk(expectedDir.toPath())) {
            files = walk.filter(Files::isRegularFile).sorted().toList();
        } catch (final IOException e) {
            Assert.fail(EXPECTED, "遍历失败: " + e);
            return;
        }

        for (final Path file : files) {
            final String relPath = relativize(expectedDir.toPath(), file);
            final String name = file.getFileName().toString();
            final ReferenceFormat format = ReferenceFormat.matchByFileName(name);

            if (format == null) {
                Assert.fail(relPath, "后缀未登记，无法映射到任何导出方法（见 samples/README.md §2）");
                continue;
            }
            if (mapped.contains(relPath)) {
                continue;
            }
            final String stem = relPath.substring(0, relPath.length() - format.label().length());
            Assert.fail(relPath, "找不到对应输入（应有 " + INPUT + "/" + stem + INPUT_EXT
                    + "；本次共 " + inputCount + " 个输入）");
        }
    }

    private static String describe(final Map<String, Integer> compared) {
        final List<String> parts = new ArrayList<>(compared.size());
        for (final Map.Entry<String, Integer> entry : compared.entrySet()) {
            parts.add(entry.getKey() + "×" + entry.getValue());
        }
        return String.join(" ", parts);
    }

    private static List<Path> listInputs(final Path inputDir) {
        try (Stream<Path> walk = Files.walk(inputDir)) {
            final List<Path> files = new ArrayList<>();
            walk.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(INPUT_EXT))
                    .forEach(files::add);
            files.sort(Comparator.comparing(p -> relativize(inputDir, p)));
            return files;
        } catch (final IOException e) {
            Assert.fail(INPUT, "遍历失败: " + e);
            return List.of();
        }
    }

    private static String relativize(final Path base, final Path path) {
        return base.relativize(path).toString().replace(File.separatorChar, '/');
    }

    private static void writeFile(final Path path, final String content, final String label) {
        try {
            final Path parent = path.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(path, content + "\n", StandardCharsets.UTF_8);
        } catch (final IOException e) {
            Assert.fail(label, "写出失败: " + e);
        }
    }

    private static Status expectFailStatus(final String fileName) {
        for (final Map.Entry<String, Status> entry : EXPECT_FAIL.entrySet()) {
            if (fileName.contains(entry.getKey())) {
                return entry.getValue();
            }
        }
        return null;
    }

    private static void assertFails(final String label, final String raw, final Status expected) {
        try {
            LyricObject.parse(raw);
            Assert.fail(label, "期望 " + expected + " 但解析成功了");
        } catch (final LyricParseException e) {
            Assert.eq(expected, e.getStatus(), label + "：失败状态");
            System.out.println("  [done] " + label + "  -> " + e.getStatus());
        }
    }
}