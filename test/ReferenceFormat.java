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

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 参考输出后缀 ↔ 导出方法 的映射（唯一事实来源）。
 *
 * <p>与 {@code samples/README.md} §2 的命名表一一对应：</p>
 *
 * <pre>
 * 原文：&lt;stem&gt;.&lt;ext&gt;          例 20-xxx.ttml / 20-xxx.lrc / 20-xxx.ass
 * 翻译：&lt;stem&gt;.ts.&lt;ext&gt;       例 20-xxx.ts.lrc（必须是 QQ 音乐歌词的翻译输出）
 * 音译：&lt;stem&gt;.roma.&lt;ext&gt;     例 20-xxx.roma.lrc
 * AMLL：&lt;stem&gt;.amll           （不写 .amll.ttml，避免与 TTML 参考输出撞名）
 * </pre>
 *
 * <p>{@link #ALL} 同时也是测试的"能力清单"：参考文件存在而对应导出器未实现时，测试会明确报错，
 * 而不是静默跳过。</p>
 */
final class ReferenceFormat {

    /** 导出函数：由 {@link LyricObject} 产出某一份参考输出对应的文本 */
    @FunctionalInterface
    interface Export {
        String apply(LyricObject lyric) throws Exception;
    }

    /** 扩展名 / 后缀段，如 {@code ttml}、{@code amll}、{@code lrc}、{@code qrc} */
    final String ext;

    /** {@code ""} = 原文；{@code ts} = 翻译；{@code roma} = 音译 */
    final String variant;

    /** 取自哪个方法 / 哪个返回值（仅用于文档与报错提示） */
    final String from;

    /** 比对前的归一化（null = 不归一化） */
    private final java.util.function.UnaryOperator<String> normalizer;

    /** null = 导出器尚未实现 */
    private final Export exporter;

    private ReferenceFormat(final String ext, final String variant, final String from, final Export exporter) {
        this(ext, variant, from, exporter, null);
    }

    private ReferenceFormat(final String ext, final String variant, final String from,
                            final Export exporter, final java.util.function.UnaryOperator<String> normalizer) {
        this.ext = ext;
        this.variant = variant;
        this.from = from;
        this.exporter = exporter;
        this.normalizer = normalizer;
    }

    /** 对参考与实测两侧都做归一化；null 则原样返回 */
    String normalize(final String text) {
        return this.normalizer == null || text == null ? text : this.normalizer.apply(text);
    }

    boolean implemented() {
        return this.exporter != null;
    }

    /** 参考输出文件名后缀（含前导点），如 {@code .ttml} / {@code .ts.lrc} */
    String label() {
        return this.variant.isEmpty() ? "." + this.ext : "." + this.variant + "." + this.ext;
    }

    /** 由输入主名生成参考/实际输出文件名，如 {@code 20-xxx.ts.lrc} */
    String fileName(final String stem) {
        return stem + label();
    }

    String export(final LyricObject lyric) throws Exception {
        if (this.exporter == null) {
            throw new IllegalStateException("导出器未实现：" + this.from);
        }
        return this.exporter.apply(lyric);
    }

    // region 能力清单

    /**
     * KRC 参考里的翻译语言是英文（{@code [language:…]} 的 type=1 是逐行的 en 译文），
     * 而不是 {@code selectLang} 会选中的 zh-Hant；这里显式指定以匹配参考。
     */
    private static final String KRC_TS_LANG = "en";

    /**
     * 全部已登记的输出。<b>后缀与 {@code samples/expected/} 里的实际文件一致</b>：
     * {@code .translrc} / {@code .romaqrc} / {@code .withroma.lrc} 这类不带分隔点的写法也要能识别。
     *
     * <p>翻译/音译语言沿用与 {@code toTtml} 相同的选择规则（zh-Hans → zh-CN → zh-Hant →
     * 任意 zh* → 首个），由各导出方法自己处理。本样本里翻译只有 {@code zh-Hant}（逐字 replacement）、
     * 音译只有 {@code zh-Latn-pinyin}，所以选中的就是它们。</p>
     */
    static final List<ReferenceFormat> ALL = List.of(
            new ReferenceFormat("ttml", "", "toTtml()", LyricObject::toTtml),
            new ReferenceFormat("amll", "", "toAmll()", LyricObject::toAmll),
            new ReferenceFormat("lrc", "", "toLrc(\"\")（单串，含主行与副行）", lyric -> lyric.toLrc("")),
            new ReferenceFormat("lrc", "withroma", "toLrc(\"x-roman:<lang>\")", lyric -> lyric.toLrc("x-roman:" + lyric.preferredTransliterationLang())),
            new ReferenceFormat("translrc", "", "toQrc(ts, roma)[1]（逐字翻译→QRC 风格；逐行时退回 LRC 风格）", lyric -> qrcOf(lyric).translation()),
            new ReferenceFormat("qrc", "", "toQrc(ts, roma)[0]", lyric -> qrcOf(lyric).original()),
            new ReferenceFormat("romaqrc", "", "toQrc(ts, roma)[2]（getSubLRC，LRC 风格）", lyric -> qrcOf(lyric).roma()),
            new ReferenceFormat("yrc", "", "toYrc(lang)[0]", lyric -> lyric.toYrc(lyric.preferredTranslationLang()).original()),
            new ReferenceFormat("lys", "", "toLys(lang)[0]（[property]字(begin,dur)…；bg 行另起一行）", lyric -> lyric.toLys(lyric.preferredTranslationLang()).original()),
            new ReferenceFormat("krc", "", "toKrc(\"en\", roma)（参考的翻译取英文，音译取 zh-Latn-pinyin）", lyric -> lyric.toKrc(KRC_TS_LANG, lyric.preferredTransliterationLang())),
            new ReferenceFormat("spl", "", "toSpl()（[mm:ss.mmm]<mm:ss.mmm>字…[end]，含零宽空格与 +1ms 错开）", LyricObject::toSpl),
            new ReferenceFormat("ass", "", "toAss()（参考经 Aegisub 另存，比对前归一化：颜色/Project Garbage/PlayRes）", LyricObject::toAss, ReferenceFormat::normalizeAss),
            new ReferenceFormat("txt", "", "toTxt()", LyricObject::toTxt));

    /** QRC 一组三份共用一次导出，语言按 selectLang 规则取 */
    private static LyricObject.QrcOutput qrcOf(final LyricObject lyric) {
        return lyric.toQrc(lyric.preferredTranslationLang(), lyric.preferredTransliterationLang());
    }

    /**
     * ASS 归一化：参考文件是经 Aegisub 另存过的（见 OPEN-ISSUES.md 问题 B），三处与生成无关的差异要抹平：
     * <ol>
     *   <li>颜色字面量：{@code &H0000FF&} ↔ {@code &H000000FF&}（Aegisub 补成 8 位）→ 左侧补零到 8 位；</li>
     *   <li>{@code [Aegisub Project Garbage]} 里多出的 {@code Scroll Position} / {@code Active Line} → 删掉；</li>
     *   <li>{@code PlayResX/Y}：上游取屏幕尺寸，机器相关 → 整行抹掉；</li>
     *   <li>行尾空白：Aegisub 另存时会去掉 {@code Text} 字段的行尾空格（源文本里确实有，如
     *       逐行译文后接背景 span 时留的空格）→ 每行 {@code stripTrailing}。 </li>
     * </ol>
     */
    private static String normalizeAss(final String text) {
        final StringBuilder out = new StringBuilder(text.length());
        for (final String line : text.split("\n", -1)) {
            if (line.startsWith("Scroll Position:") || line.startsWith("Active Line:")
                    || line.startsWith("PlayResX:") || line.startsWith("PlayResY:")) {
                continue;
            }
            out.append(java.util.regex.Pattern.compile("&H([0-9A-Fa-f]{1,8})&?")
                    .matcher(line)
                    .replaceAll(m -> "&H" + "0".repeat(8 - m.group(1).length()) + m.group(1))
                    .stripTrailing())
                    .append('\n');
        }
        return out.toString();
    }

    /** 后缀 → 格式，用于把参考目录里的文件名反查成"该跑哪个导出" */
    private static final Map<String, ReferenceFormat> BY_LABEL = ALL.stream()
            .collect(Collectors.toMap(ReferenceFormat::label, Function.identity()));

    /** 按文件名反查（最长后缀优先，避免 {@code .ttml} 抢走 {@code .amll} 之类） */
    static ReferenceFormat matchByFileName(final String fileName) {
        ReferenceFormat hit = null;
        for (final ReferenceFormat format : ALL) {
            if (fileName.endsWith(format.label())
                    && (hit == null || format.label().length() > hit.label().length())) {
                hit = format;
            }
        }
        return hit;
    }

    /** 输入文件主名（去掉 {@code .ttml}）→ 该输入的参考输出应有的一组文件名 */
    static String stemOf(final String fileName) {
        return fileName.endsWith(".ttml")
                ? fileName.substring(0, fileName.length() - ".ttml".length())
                : fileName;
    }

    @Override
    public String toString() {
        return implemented() ? label() : label() + "(未实现: " + this.from + ")";
    }

    // endregion
}