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
import java.util.Map;
import java.util.TreeMap;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * 一行歌词，对应上游 {@code lyric_line/LyricLine}。
 *
 * <p>一个 {@code LyricLine} 可以是：普通 {@code <p>}、背景行（{@code ttm:role="x-bg"}）、
 * 或逐字翻译/音译的 {@code <text for="Lx">}。</p>
 */
public final class LyricLine {

    /** 音节对齐的时间容差（毫秒），与上游一致 */
    private static final long MATCH_TOLERANCE = 100L;

    /**
     * 背景行只有一个纯文本音节时，{@code getLineBegin()} 退回的时间。
     * <p>上游写的是 {@code LyricTime::parse("9:59:59:999")}，等于 35 999 999ms，
     * 而不是它自己的 {@code LyricTime::max()}（5 999 999ms）。为保持输出一致，这里跟随字面值。</p>
     */
    private static final LyricTime BG_BEGIN_FALLBACK = LyricTime.ofMillis(35_999_999L);

    /** 同上的 song 尾：上游写的是 {@code parse("0:000")}，即 0 */
    private static final LyricTime BG_END_FALLBACK = LyricTime.MIN;

    private LyricLine bgLine;
    private final List<LyricSyl> syls = new ArrayList<>();

    private LyricTime begin = LyricTime.MIN;
    private LyricTime end = LyricTime.MAX;

    private String agent = "";
    private String key = "";
    private boolean duet;
    private boolean bg;

    /** 音译：lang -> 附加行 */
    private final TreeMap<String, LyricTrans> transliteration = new TreeMap<>();

    /** 翻译：lang -> 附加行 */
    private final TreeMap<String, LyricTrans> translation = new TreeMap<>();

    LyricLine() {
    }

    /**
     * 对应上游 {@code LyricLine::fromTTML}。
     *
     * @param p      当前元素（{@code <p>}、{@code x-bg span} 或 {@code <text>}）
     * @param parent 仅背景行非 null
     * @param obj    用于回挂附加行与读取默认语言
     */
    public static LyricLine fromTtml(final Element p, final LyricLine parent, final LyricObject obj)
            throws LyricParseException {
        if (p == null) {
            throw new LyricParseException(Status.INVALID_STRUCTURE, "null line element");
        }

        final LyricLine line = new LyricLine();
        line.bg = parent != null;

        // 只有"顶层 <p>"携带行级 begin/end/key；<text> 与 x-bg 沿用默认值
        if (parent == null && "p".equals(p.getTagName())) {
            line.begin = LyricTime.parse(DomUtils.attr(p, "begin"));
            line.end = LyricTime.parse(DomUtils.attr(p, "end"));
            line.key = DomUtils.attr(p, "itunes:key");
        }

        if (DomUtils.hasAttr(p, "ttm:agent")) {
            line.agent = DomUtils.attr(p, "ttm:agent");
        }

        final NodeList children = DomUtils.children(p);
        for (int i = 0; i < children.getLength(); ++i) {
            final Node node = children.item(i);
            final Element span = DomUtils.asElement(node);

            if (span != null && DomUtils.hasAttr(span, "ttm:role")) {
                final String role = DomUtils.attr(span, "ttm:role");

                if ("x-bg".equals(role)) {
                    line.bgLine = fromTtml(span, line, obj);
                } else {
                    final String text = DomUtils.childText(span.getFirstChild());
                    final String lang = DomUtils.hasAttr(span, "xml:lang")
                            ? DomUtils.attr(span, "xml:lang")
                            : obj.getLang() + "-Latn";

                    if ("x-translation".equals(role)) {
                        applySubLine(line, parent, SubType.TRANSLATION, lang, text);
                    } else if ("x-roman".equals(role)) {
                        applySubLine(line, parent, SubType.TRANSLITERATION, lang, text);
                    }
                }
            } else {
                line.syls.add(LyricSyl.fromTtml(node));
            }
        }

        if (line.syls.isEmpty()) {
            line.syls.add(LyricSyl.fromText(""));
        } else if (line.syls.size() > 1) {
            fillTextSyllableTimes(line);
        }

        if (line.bg) {
            TextUtils.normalizeBrackets(line);
        } else if (!"text".equals(p.getTagName())) {
            // DELTA(§8 F10)：上游连 <text> 的附加行也会以空 key 注册到文档级表里，造成空 key 污染
            if (!line.translation.isEmpty()) {
                obj.appendSubLine(SubType.TRANSLATION, line.translation, line.key);
            }
            if (!line.transliteration.isEmpty()) {
                obj.appendSubLine(SubType.TRANSLITERATION, line.transliteration, line.key);
            }
        }

        return line;
    }

    /** 文本型音节的 begin/end 取相邻音节（首尾则取行级时间） */
    private static void fillTextSyllableTimes(final LyricLine line) {
        for (int i = 0; i < line.syls.size(); ++i) {
            final LyricSyl syl = line.syls.get(i);
            if (!syl.getIsText()) {
                continue;
            }
            syl.setBegin(i > 0 ? line.syls.get(i - 1).getEnd() : line.begin);
            syl.setEnd(i < line.syls.size() - 1 ? line.syls.get(i + 1).getBegin() : line.end);
        }
    }

    /**
     * 把一个 {@code x-translation}/{@code x-roman} span 挂到本行或父行上。
     *
     * <p>背景行的译文要挂到父行的 {@code LineText.bgText}；普通行直接挂 {@code text}。
     * 上游通过可变 {@code shared_ptr} 就地改写，这里用不可变 record 替换实现，语义等价。</p>
     */
    private static void applySubLine(final LyricLine line, final LyricLine parent, final SubType role,
                                     final String lang, final String rawText) {
        final Map<String, LyricTrans> target = role == SubType.TRANSLATION ? line.translation : line.transliteration;

        if (!line.bg) {
            final LyricTrans current = target.get(lang);
            target.put(lang, current instanceof final LyricTrans.LineText existing
                    ? new LyricTrans.LineText(rawText, existing.bgText())
                    : new LyricTrans.LineText(rawText, null));
            return;
        }

        // 背景行：原文进父行，自身留一份纯文本
        final String text = TextUtils.normalizeBrackets(rawText);
        final Map<String, LyricTrans> parentTarget =
                role == SubType.TRANSLATION ? parent.translation : parent.transliteration;
        final LyricTrans current = parentTarget.get(lang);
        parentTarget.put(lang, current instanceof final LyricTrans.LineText existing
                ? new LyricTrans.LineText(existing.text(), text)
                : new LyricTrans.LineText("", text));
        target.put(lang, new LyricTrans.Plain(text));
    }

    /** 对应上游 {@code toTTML} */
    public String toTtml() {
        return "<p"
                + Xml.attr("begin", getLineBegin().toString(0, false, true))
                + Xml.attr("end", getLineEnd().toString(0, false, true))
                + Xml.attr("itunes:key", this.key)
                + Xml.attr("ttm:agent", this.agent)
                + ">" + toInnerTtml(false) + "</p>";
    }

    /** 对应上游 {@code toInnerTTML}：只有行内内容；背景行内容用圆括号包裹（字符级手术保持一致） */
    public String toInnerTtml(final boolean xmlns) {
        final List<String> text = new ArrayList<>(this.syls.size());
        for (final LyricSyl syl : this.syls) {
            text.add(syl.toTtml(xmlns));
        }

        if (this.bg && !text.isEmpty()) {
            final String first = text.get(0);
            final int gt = first.indexOf('>');
            text.set(0, gt >= 0
                    ? first.substring(0, gt + 1) + "(" + first.substring(gt + 1)
                    : "(" + first);

            final int lastIndex = text.size() - 1;
            final String last = text.get(lastIndex);
            final int lt = last.lastIndexOf('<');
            text.set(lastIndex, lt >= 0
                    ? last.substring(0, lt) + ")" + last.substring(lt)
                    : last + ")");
        }

        String ret = String.join("", text);
        if (this.bgLine != null) {
            ret += " <span"
                    + Xml.attr("ttm:role", "x-bg")
                    + (this.bgLine.agent.isEmpty() ? "" : Xml.attr("ttm:agent", this.bgLine.agent))
                    + (xmlns ? Xml.attr("xmlns:ttm", Xml.TTM_NS) + Xml.attr("xmlns", Xml.TTML_NS) : "")
                    + ">" + this.bgLine.toInnerTtml(false) + "</span>";
        }
        return ret;
    }

    public String toInnerTtml() {
        return toInnerTtml(false);
    }

    /** 行文本（音节文本直接拼接） */
    public String toTxt() {
        final List<String> parts = new ArrayList<>(this.syls.size());
        for (final LyricSyl syl : this.syls) {
            parts.add(syl.getText());
        }
        return String.join("", parts);
    }

    /** 一行 LRC 的产出：原文行 + 需插在它之前的副行（背景行 / 翻译 / 音译） */
    public record LineLrc(String original, List<String> subLines) {
    }

    /**
     * 对应上游 {@code LyricLine::toLRC(extra)}。
     *
     * @param extra {@code "x-trans:<lang>"} 取翻译、{@code "x-roman:<lang>"} 取音译，其它值只输出原文
     */
    public LineLrc toLrc(final String extra) {
        final String original = "[" + getLineBegin().toString(true, true, true) + "]" + toTxt();
        final List<String> subLines = new ArrayList<>(2);

        if (this.bgLine != null) {
            subLines.add("(" + this.bgLine.toTxt() + ")");
        }

        final String lang = extra.substring(extra.lastIndexOf(':') + 1);
        LyricTrans sub = null;
        if (extra.startsWith("x-roman")) {
            sub = this.transliteration.get(lang);
        } else if (extra.startsWith("x-trans")) {
            sub = this.translation.get(lang);
        }

        // 上游只处理 LyricLine 与 pair 两种变体，Plain（纯字符串）忽略
        if (sub instanceof final LyricTrans.SyllableLine syllableLine) {
            subLines.add(syllableLine.line().toTxt());
            if (syllableLine.line().bgLine != null) {
                subLines.add("(" + syllableLine.line().bgLine.toTxt() + ")");
            }
        } else if (sub instanceof final LyricTrans.LineText lineText) {
            if (!lineText.text().isEmpty()) {
                subLines.add(lineText.text());
            }
            if (lineText.bgText() != null) {
                subLines.add("(" + lineText.bgText() + ")");
            }
        }

        return new LineLrc(original, subLines);
    }

    /** 对应上游 {@code LyricLine::toLRC()}（无参）：仅原文，时间取 {@code getInnerBegin()} */
    public String toLrc() {
        return "[" + getInnerBegin().toString(true, false, true) + "]" + toTxt();
    }

    /**
     * 对应上游 {@code toInnerQRC}：音节级 QRC 片段。
     *
     * <p>文本音节写成 {@code 文本(上一次有效结束,0)}；背景行把括号“印”到首尾音节上，
     * 首音节加 {@code (}、末音节在最后一个 {@code (} 前插 {@code )}（与上游字符手术一致）。</p>
     */
    public String toInnerQrc() {
        final List<String> text = new ArrayList<>(this.syls.size());
        LyricTime last = getInnerBegin();

        for (final LyricSyl syl : this.syls) {
            if (syl.isText()) {
                text.add(syl.getText() + "(" + last.millis() + ",0)");
            } else {
                text.add(syl.toQrc());
                last = syl.getEnd();
            }
        }

        if (this.bg && !text.isEmpty()) {
            text.set(0, "(" + text.get(0));
            final int lastIndex = text.size() - 1;
            final String lastToken = text.get(lastIndex);
            final int paren = lastToken.lastIndexOf('(');
            text.set(lastIndex, paren >= 0
                    ? lastToken.substring(0, paren) + ")" + lastToken.substring(paren)
                    : lastToken + ")");
        }

        return String.join("", text);
    }

    /**
     * 对应上游 {@code LyricLine::toLYS(lang, have_bg, have_duet)}：{@code [property]} + 逐音节
     * {@code 字(begin,dur)}（绝对毫秒，与 QRC 共用 {@link LyricSyl#toQrc()}）；含背景行时再换行追一行。
     *
     * <p>{@code property = (have_bg + is_bg) * 3 + have_duet + is_duet}：本样本 haveBg=true、无对唱，
     * 主行为 3、背景行为 6（与参考一致）。上游未使用 {@code lang} 参数，此处保留以对齐签名。</p>
     */
    public String toLys(final String lang, final boolean haveBg, final boolean haveDuet) {
        final int property = ((haveBg ? 1 : 0) + (this.bg ? 1 : 0)) * 3
                + (haveDuet ? 1 : 0) + (this.duet ? 1 : 0);

        final List<String> text = new ArrayList<>(this.syls.size() + 2);
        text.add("[" + property + "]");
        for (final LyricSyl syl : this.syls) {
            text.add(syl.toQrc());
        }
        if (this.bgLine != null) {
            text.add("\n");
            text.add(this.bgLine.toLys(lang, haveBg, haveDuet));
        }
        return String.join("", text);
    }

    /** 对应上游 {@code toQRC()}：一行 QRC；含背景行时再追加一行 */
    public String toQrc() {
        final List<String> text = new ArrayList<>(3);
        text.add("[" + getInnerBegin().millis() + ","
                + Math.max(0L, getInnerDuration().millis()) + "]" + toInnerQrc());
        if (this.bgLine != null) {
            text.add("\n");
            text.add(this.bgLine.toQrc());
        }
        return String.join("", text);
    }

    /** 对应上游 {@code toAMLL}：行级 AMLL（子译/音译作为子 span，背景行同时也带进来） */
    public String toAmll() {
        final List<String> sylList = new ArrayList<>(this.syls.size());
        for (final LyricSyl syl : this.syls) {
            sylList.add(syl.toAmll());
        }

        if (this.bg && !sylList.isEmpty()) {
            final String first = sylList.get(0);
            final int gt = first.indexOf('>');
            sylList.set(0, gt >= 0
                    ? first.substring(0, gt + 1) + "(" + first.substring(gt + 1)
                    : "(" + first);

            final int lastIndex = sylList.size() - 1;
            final String last = sylList.get(lastIndex);
            final int lt = last.lastIndexOf('<');
            sylList.set(lastIndex, lt >= 0
                    ? last.substring(0, lt) + ")" + last.substring(lt)
                    : last + ")");
        }

        final List<String> subLineList = new ArrayList<>(this.translation.size() + this.transliteration.size() + 1);
        for (final Map.Entry<String, LyricTrans> entry : this.translation.entrySet()) {
            subLineList.add("<span" + Xml.attr("ttm:role", "x-translation") + Xml.attr("xml:lang", entry.getKey())
                    + ">" + subContext(entry.getValue()) + "</span>");
        }
        for (final Map.Entry<String, LyricTrans> entry : this.transliteration.entrySet()) {
            subLineList.add("<span" + Xml.attr("ttm:role", "x-roman") + Xml.attr("xml:lang", entry.getKey())
                    + ">" + subContext(entry.getValue()) + "</span>");
        }
        if (this.bgLine != null) {
            subLineList.add(this.bgLine.toAmll());
        }

        final String tag = this.bg ? "span" : "p";
        final String attrs = this.bg
                ? Xml.attr("ttm:role", "x-bg")
                : Xml.attr("ttm:agent", this.duet ? "v2" : "v1") + Xml.attr("itunes:key", this.key);

        return "<" + tag + attrs
                + Xml.attr("begin", this.begin.toString(1))
                + Xml.attr("end", this.end.toString(1))
                + ">" + String.join("", sylList) + String.join("", subLineList) + "</" + tag + ">";
    }

    /** 子行内容：上游此处不做 HTML 转义，保持一致 */
    private static String subContext(final LyricTrans content) {
        if (content instanceof final LyricTrans.Plain plain) {
            return plain.text() == null ? "" : plain.text();
        }
        if (content instanceof final LyricTrans.LineText lineText) {
            return lineText.text() == null ? "" : lineText.text();
        }
        if (content instanceof final LyricTrans.SyllableLine syllableLine) {
            return syllableLine.line().toTxt();
        }
        return "";
    }

    /** 对应上游 {@code toInnerYRC}：注意这里**不**给背景行加括号（与 QRC 不同） */
    public String toInnerYrc() {
        final List<String> text = new ArrayList<>(this.syls.size());
        LyricTime last = getInnerBegin();

        for (final LyricSyl syl : this.syls) {
            if (syl.isText()) {
                text.add("<" + last.millis() + ",0,0>" + syl.getText());
            } else {
                text.add(syl.toYrc());
                last = syl.getEnd();
            }
        }

        return String.join("", text);
    }

    /** 对应上游 {@code toYRC()}：一行 YRC；含背景行时再追加一行 */
    public String toYrc() {
        final List<String> text = new ArrayList<>(3);
        text.add("[" + getInnerBegin().millis() + ","
                + Math.max(0L, getInnerDuration().millis()) + "]" + toInnerYrc());
        if (this.bgLine != null) {
            text.add("\n");
            text.add(this.bgLine.toYrc());
        }
        return String.join("", text);
    }

    /** SPL 里的一条带时间行 */
    public record SplWord(LyricTime time, String text) {
    }

    /** SPL 里的一个条目：{@code isWord=false} 表示无时间戳的纯文本行（逐行译文） */
    public record SplEntry(boolean isWord, LyricTime time, String text) {
    }

    /** 对应上游 {@code toSingleSPL}：单行 SPL（{@code <mm:ss.mmm>字…[end]}，背景行用括号包裹） */
    public SplWord toSingleSpl() {
        final List<String> line = new ArrayList<>(this.syls.size() + 2);
        LyricTime last = getInnerBegin();

        for (final LyricSyl syl : this.syls) {
            if (syl.getBegin().compareTo(last) > 0) {
                // 含零宽空格 U+200B，与上游一致
                line.add("<" + last.toString(true, false, true) + ">\u200B");
            }
            line.add(syl.toSpl());
            if (!syl.isText()) {
                last = syl.getEnd();
            }
        }
        line.add("[" + getInnerEnd().toString(true, false, true) + "]");

        String lineText = String.join("", line);
        if (this.bg) {
            final int gt = lineText.indexOf('>');
            lineText = gt >= 0 ? lineText.substring(0, gt + 1) + "(" + lineText.substring(gt + 1) : "(" + lineText;
            final int bracket = lineText.lastIndexOf('[');
            lineText = bracket >= 0
                    ? lineText.substring(0, bracket) + ")" + lineText.substring(bracket)
                    : lineText + ")";
        }

        return new SplWord(getInnerBegin(), lineText);
    }

    /** 对应上游 {@code toSPL()}：本行（含背景行递归）拆成若干 SPL 条目 */
    public List<SplEntry> toSpl() {
        final List<String> plainLines = new ArrayList<>(2);
        final List<SplWord> wordLines = new ArrayList<>(3);

        for (final LyricTrans content : this.transliteration.values()) {
            if (content instanceof final LyricTrans.LineText lineText) {
                if (!lineText.text().isEmpty()) {
                    plainLines.add(lineText.text());
                }
            } else if (content instanceof final LyricTrans.SyllableLine syllableLine) {
                wordLines.add(syllableLine.line().toSingleSpl());
            } else if (content instanceof final LyricTrans.Plain plain && plain.text() != null) {
                plainLines.add(plain.text());
            }
        }

        wordLines.add(toSingleSpl());

        for (final LyricTrans content : this.translation.values()) {
            if (content instanceof final LyricTrans.LineText lineText) {
                if (!lineText.text().isEmpty()) {
                    plainLines.add(lineText.text());
                }
            } else if (content instanceof final LyricTrans.SyllableLine syllableLine) {
                wordLines.add(syllableLine.line().toSingleSpl());
            } else if (content instanceof final LyricTrans.Plain plain && plain.text() != null) {
                plainLines.add(plain.text());
            }
        }

        final List<SplEntry> list = new ArrayList<>(wordLines.size() + plainLines.size() + 1);
        for (final SplWord word : wordLines) {
            list.add(new SplEntry(true, word.time(), word.text()));
        }
        for (final String line : plainLines) {
            list.add(new SplEntry(false, LyricTime.MIN, line));
        }
        if (this.bgLine != null) {
            list.addAll(this.bgLine.toSpl());
        }
        return list;
    }

    /** 对应上游 {@code toASS()}（默认 {@code role="orig"}） */
    public String toAss() {
        return toAss("orig", null, null, "");
    }

    public String toAss(final String role, final LyricTime parentBegin, final LyricTime parentEnd) {
        return toAss(role, parentBegin, parentEnd, "");
    }

    /**
     * 对应上游 1.6.1 的 {@code toASS(role, parent_begin, parent_end, extra_actor)}。
     *
     * @param parentBegin 为空则取 {@code getInnerBegin()}（上游用 {@code -1} 哨兵，这里用 null）
     * @param parentEnd   同上，取 {@code getInnerEnd()}
     * @param extraActor  追加到 Actor（第 5 个字段）的文本，如 {@code x-lang:de}、
     *                    {@code x-lang:zh-Hant x-replace}
     */
    public String toAss(final String role, final LyricTime parentBegin, final LyricTime parentEnd,
                        final String extraActor) {
        final LyricTime lineBegin = parentBegin != null ? parentBegin : getInnerBegin();
        final LyricTime lineEnd = parentEnd != null ? parentEnd : getInnerEnd();

        final List<String> actorParts = new ArrayList<>(3);
        if (this.bg) {
            actorParts.add("x-bg");
        }
        if (this.duet) {
            actorParts.add("x-duet");
        }
        if (extraActor != null && !extraActor.isEmpty()) {
            actorParts.add(extraActor);
        }

        final List<String> text = new ArrayList<>(this.syls.size() + 4);
        LyricTime last = getInnerBegin();
        for (final LyricSyl syl : this.syls) {
            final long interlude = syl.getBegin().millis() / 10 - last.millis() / 10;
            if (interlude != 0) {
                text.add("{\\k" + interlude + "}");
            }
            text.add(syl.toAss());
            last = syl.getEnd();
        }

        final List<String> ass = new ArrayList<>(3);
        ass.add("Dialogue: 0,"
                + lineBegin.toString(2, true, true) + ","
                + lineEnd.toString(2, true, true) + ","
                + role + ","
                + String.join(" ", actorParts) + ","
                + "0,0,0,karaoke,"
                + String.join("", text));

        for (final Map.Entry<String, LyricTrans> entry : this.transliteration.entrySet()) {
            final String lang = entry.getKey();
            final LyricTrans content = entry.getValue();
            if (content instanceof final LyricTrans.Plain plain) {
                ass.add(AssFormat.dialogue(AssFormat.STYLE_ROMA, "x-lang:" + lang, lineBegin, lineEnd, plain.text()));
            } else if (content instanceof final LyricTrans.LineText lineText) {
                if (!lineText.text().isEmpty()) {
                    ass.add(AssFormat.dialogue(AssFormat.STYLE_ROMA, "x-lang:" + lang, lineBegin, lineEnd,
                            lineText.text()));
                }
            } else if (content instanceof final LyricTrans.SyllableLine syllableLine) {
                // 逐字音译：不加 extra actor（与上游一致）
                ass.add(syllableLine.line().toAss(AssFormat.STYLE_ROMA, lineBegin, lineEnd));
            }
        }

        for (final Map.Entry<String, LyricTrans> entry : this.translation.entrySet()) {
            final String lang = entry.getKey();
            final LyricTrans content = entry.getValue();
            if (content instanceof final LyricTrans.Plain plain) {
                ass.add(AssFormat.dialogue(AssFormat.STYLE_TS, "x-lang:" + lang, lineBegin, lineEnd, plain.text()));
            } else if (content instanceof final LyricTrans.LineText lineText) {
                if (!lineText.text().isEmpty()) {
                    ass.add(AssFormat.dialogue(AssFormat.STYLE_TS, "x-lang:" + lang, lineBegin, lineEnd,
                            lineText.text()));
                }
            } else if (content instanceof final LyricTrans.SyllableLine syllableLine) {
                // 1.6.1：逐字翻译要带上语言，并用 x-replace 与整行译文区分
                ass.add(syllableLine.line().toAss(AssFormat.STYLE_TS, lineBegin, lineEnd,
                        "x-lang:" + lang + " x-replace"));
            }
        }

        if (this.bgLine != null && "orig".equals(role)) {
            ass.add(this.bgLine.toAss());
        }

        return String.join("\n", ass);
    }

    /**
     * 对应上游 {@code toKRC()}：{@code [行首,行时长]} + 逐音节 {@code <相对偏移,时长,0>字}。
     *
     * <p>行头用的是 {@code getLineDuration()}（非 inner），音节偏移相对 {@code getInnerBegin()}。</p>
     */
    public String toKrc() {
        final List<String> text = new ArrayList<>(this.syls.size() + 1);
        final LyricTime innerBegin = getInnerBegin();
        LyricTime last = innerBegin;

        text.add("[" + innerBegin.millis() + "," + getLineDuration().millis() + "]");
        for (final LyricSyl syl : this.syls) {
            if (syl.isText()) {
                text.add("<" + last.millis() + ",0,0>" + syl.getText());
            } else {
                text.add(syl.toKrc(innerBegin));
                last = syl.getEnd();
            }
        }
        return String.join("", text);
    }

    /**
     * 对应上游 {@code getSubKRC(role, lang)}：返回形如 {@code "译一","译二"} 的逗号串。
     *
     * <p>已按参考输出修正两处（详见 {@code OPEN-ISSUES.md} 问题 E）：</p>
     * <ul>
     *   <li>上游的 {@code TRANSLITERATION} 分支查的是 {@code translation} 表（F5），音译永远为空串；
     *       这里改为查 {@code transliteration}；</li>
     *   <li>上游逐字分支用 {@code LyricSyl::operator==} 对原行做对齐，而该 equals 会比较 {@code _text}
     *       （拼音 vs 原文汉字，永远不等），因此会吐出一堆 {@code ""} 填充；参考输出无空串，
     *       且已核对 33 行「元素数 == 原行音节数」，故改为按原行音节逐位输出
     *       （文本音节用自身文本，其余取音译行的非空白音节）。</li>
     * </ul>
     */
    public String getSubKrc(final SubType role, final String lang) {
        final List<String> text = new ArrayList<>(3);

        if (role == SubType.TRANSLATION) {
            final LyricTrans content = this.translation.get(lang);
            if (content instanceof final LyricTrans.SyllableLine syllableLine) {
                text.add("\"" + syllableLine.line().toTxt() + "\"");
            } else if (content instanceof final LyricTrans.LineText lineText) {
                text.add("\"" + lineText.text() + "\"");
            } else {
                text.add("\"\"");
            }
            return String.join(",", text);
        }

        final LyricTrans content = this.transliteration.get(lang);
        if (content instanceof final LyricTrans.SyllableLine syllableLine) {
            // 参考口径（已核对：33 行的元素数 == 原行音节数）：按**原行音节**逐位输出。
            //   · 原行的文本音节（如空格）→ 输出它自己的文本
            //   · 其余音节 → 按顺序取音译行里「非空白」音节的文本
            final List<LyricSyl> transSyls = new ArrayList<>();
            for (final LyricSyl s : syllableLine.line().getSyls()) {
                if (!s.getText().strip().isEmpty()) {
                    transSyls.add(s);
                }
            }
            int k = 0;
            for (final LyricSyl origSyl : this.syls) {
                if (origSyl.isText()) {
                    text.add("\"" + origSyl.getText() + "\"");
                } else if (k < transSyls.size()) {
                    text.add("\"" + transSyls.get(k++).getText() + "\"");
                } else {
                    text.add("\"\"");
                }
            }
        } else if (content instanceof final LyricTrans.LineText lineText) {
            text.add("\"" + lineText.text() + "\"");
        } else {
            text.add("\"\"");
        }
        return String.join(",", text);
    }

    /**
     * 音节对齐：把本行（译文行）的音节绑到原文行对应音节上，使时间戳一致。
     * 逐句照抄上游 {@code LyricLine::match}：两次遍历 + 首尾空白裁剪 + 尾部空格切分。
     */
    public void match(final LyricLine orig) {
        int i = 0;
        int j = 0;

        while (true) {
            while (i < this.syls.size() && isSkippable(this.syls.get(i))) {
                ++i;
            }
            if (i >= this.syls.size()) {
                break;
            }
            while (j < orig.syls.size() && isBeyondTolerance(orig.syls.get(j), this.syls.get(i))) {
                ++j;
            }

            if (i < this.syls.size() && j < orig.syls.size()) {
                this.syls.get(i).setOrig(orig.syls.get(j));
            }

            ++i;
            ++j;
            if (i >= this.syls.size() || j >= orig.syls.size()) {
                break;
            }
        }

        // 第二遍：按时间差兜底匹配（且不与已绑定的重复）
        for (int k = 0; k < this.syls.size(); ++k) {
            final LyricSyl syl = this.syls.get(k);
            if (syl.isText() || syl.getOrig() != null) {
                continue;
            }
            for (final LyricSyl origSyl : orig.syls) {
                if (origSyl.isText()) {
                    continue;
                }
                if (origSyl.getBegin().minus(syl.getBegin()).absMillis() >= MATCH_TOLERANCE
                        || origSyl.getEnd().minus(syl.getEnd()).absMillis() >= MATCH_TOLERANCE) {
                    continue;
                }
                boolean alreadyBound = false;
                for (int m = 0; m < this.syls.size(); ++m) {
                    if (m != k && this.syls.get(m).getOrig() == origSyl) {
                        alreadyBound = true;
                        break;
                    }
                }
                if (!alreadyBound) {
                    syl.setOrig(origSyl);
                    break;
                }
            }
        }

        for (final LyricSyl syl : this.syls) {
            if (syl.getOrig() == null) {
                syl.setIsText(true);
            }
        }

        for (int n = this.syls.size() - 1; n >= 0; --n) {
            final LyricSyl syl = this.syls.get(n);
            if (!syl.isText() && syl.getText().length() > 1 && syl.getText().endsWith(" ")) {
                syl.setText(syl.getText().substring(0, syl.getText().length() - 1));
                this.syls.add(n + 1, LyricSyl.fromText(" "));
            }
        }

        this.trim();

        if (this.bgLine != null && orig.bgLine != null) {
            this.bgLine.match(orig.bgLine);
        }
    }

    /** 该音节是否在"定位原文"时被跳过 */
    private static boolean isSkippable(final LyricSyl syl) {
        return syl.getIsText()
                || syl.getText().strip().isEmpty()
                || TextUtils.isSymbol(syl.getText());
    }

    /** 该原文音节是否与当前音节时间差过大（或本身就该跳过） */
    private static boolean isBeyondTolerance(final LyricSyl origSyl, final LyricSyl syl) {
        return isSkippable(origSyl)
                || origSyl.getBegin().minus(syl.getBegin()).absMillis() > MATCH_TOLERANCE
                || origSyl.getEnd().minus(syl.getEnd()).absMillis() > MATCH_TOLERANCE;
    }

    /** 去掉首尾"无原文绑定且纯空白"的音节 */
    public void trim() {
        while (!this.syls.isEmpty()) {
            final LyricSyl first = this.syls.get(0);
            if (first.getOrig() == null && first.getText().strip().isEmpty()) {
                this.syls.remove(0);
            } else {
                break;
            }
        }
        while (!this.syls.isEmpty()) {
            final LyricSyl last = this.syls.get(this.syls.size() - 1);
            if (last.getOrig() == null && last.getText().strip().isEmpty()) {
                this.syls.remove(this.syls.size() - 1);
            } else {
                break;
            }
        }
    }

    /** 对应上游 {@code appendSubLine}：接收文档下发的附加行 */
    public void appendSubLine(final SubType role, final String lang, final LyricTrans content) {
        final Map<String, LyricTrans> target = role == SubType.TRANSLATION ? this.translation : this.transliteration;
        target.put(lang, content);

        // 逐行译文：背景行只取括号里的那份（上游对 pair 分支的处理）
        if (content instanceof final LyricTrans.LineText lineText) {
            if (this.bgLine != null && lineText.bgText() != null) {
                final Map<String, LyricTrans> bgTarget = role == SubType.TRANSLATION
                        ? this.bgLine.translation : this.bgLine.transliteration;
                bgTarget.put(lang, new LyricTrans.Plain(lineText.bgText()));
            }
            return;
        }

        if (!(content instanceof final LyricTrans.SyllableLine syllableLine)) {
            return;
        }
        final LyricLine subLine = syllableLine.line();
        subLine.setBegin(this.begin);
        subLine.setEnd(this.end);
        if (this.bgLine == null || subLine.bgLine == null) {
            return;
        }
        subLine.bgLine.setBegin(this.bgLine.begin);
        subLine.bgLine.setEnd(this.bgLine.end);
        final Map<String, LyricTrans> bgTarget = role == SubType.TRANSLATION
                ? this.bgLine.translation : this.bgLine.transliteration;
        bgTarget.put(lang, new LyricTrans.SyllableLine(subLine.bgLine));
    }

    public LyricTime getLineBegin() {
        if (this.bg) {
            if (this.syls.size() > 1) {
                return this.syls.get(0).isText()
                        ? this.syls.get(1).getBegin()
                        : this.syls.get(0).getBegin();
            }
            if (this.syls.isEmpty()) {
                return this.begin;
            }
            return this.syls.get(0).isText() ? BG_BEGIN_FALLBACK : this.syls.get(0).getBegin();
        }
        return this.bgLine != null
                ? min(this.bgLine.getLineBegin(), this.begin)
                : this.begin;
    }

    public LyricTime getLineEnd() {
        if (this.bg) {
            if (this.syls.size() > 1) {
                return this.syls.get(this.syls.size() - 1).isText()
                        ? this.syls.get(this.syls.size() - 2).getEnd()
                        : this.syls.get(this.syls.size() - 1).getEnd();
            }
            if (this.syls.isEmpty()) {
                return this.end;
            }
            return this.syls.get(0).isText() ? BG_END_FALLBACK : this.syls.get(0).getEnd();
        }
        return this.bgLine != null
                ? max(this.bgLine.getLineEnd(), this.end)
                : this.end;
    }

    public LyricTime getLineDuration() {
        return getLineEnd().minus(getLineBegin());
    }

    /** 第一个"有效音节"的 begin（无有效音节时退回行 begin） */
    public LyricTime getInnerBegin() {
        for (final LyricSyl syl : this.syls) {
            if (!syl.isText()) {
                return max(this.begin, syl.getBegin());
            }
        }
        return this.begin;
    }

    /** 最后一个"有效音节"的 end */
    public LyricTime getInnerEnd() {
        for (int i = this.syls.size() - 1; i >= 0; --i) {
            final LyricSyl syl = this.syls.get(i);
            if (!syl.isText()) {
                return min(this.end, syl.getEnd());
            }
        }
        return this.end;
    }

    public LyricTime getInnerDuration() {
        return getInnerEnd().minus(getInnerBegin());
    }

    private static LyricTime min(final LyricTime a, final LyricTime b) {
        return a.compareTo(b) <= 0 ? a : b;
    }

    private static LyricTime max(final LyricTime a, final LyricTime b) {
        return a.compareTo(b) >= 0 ? a : b;
    }

    public LyricTime getBegin() {
        return this.begin;
    }

    public void setBegin(final LyricTime time) {
        this.begin = time;
    }

    public LyricTime getEnd() {
        return this.end;
    }

    public void setEnd(final LyricTime time) {
        this.end = time;
    }

    public LyricTime getDuration() {
        return this.end.minus(this.begin);
    }

    public String getAgent() {
        return this.agent;
    }

    public String getKey() {
        return this.key;
    }

    public void setKey(final String key) {
        this.key = key == null ? "" : key;
    }

    public boolean isDuet() {
        return this.duet;
    }

    public void setIsDuet(final boolean isDuet) {
        this.duet = isDuet;
        if (this.bgLine != null) {
            this.bgLine.duet = isDuet;
        }
    }

    public boolean haveBgLine() {
        return this.bgLine != null;
    }

    public LyricLine getBgLine() {
        return this.bgLine;
    }

    public List<LyricSyl> getSyls() {
        return this.syls;
    }

    public Map<String, LyricTrans> getTranslation() {
        return this.translation;
    }

    public Map<String, LyricTrans> getTransliteration() {
        return this.transliteration;
    }

    LyricSyl firstSyl() {
        return this.syls.isEmpty() ? null : this.syls.get(0);
    }

    LyricSyl lastSyl() {
        return this.syls.isEmpty() ? null : this.syls.get(this.syls.size() - 1);
    }

    public void removeRuby() {
        for (final LyricSyl syl : this.syls) {
            syl.removeRuby();
        }
    }

    @Override
    public String toString() {
        return "LyricLine{" + this.key + " [" + getLineBegin() + " -> " + getLineEnd() + "]}";
    }
}