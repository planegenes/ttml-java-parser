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

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * 音节，对应上游 {@code lyric_syl/LyricSyl}。
 *
 * <p>同时承担三种角色：TTML 中一个 {@code <span>}、一个纯文本节点（{@code isText}）、
 * 以及注音（ruby）的一个读音单元。</p>
 */
public final class LyricSyl {

    private String text = "";
    private LyricTime begin = new LyricTime(0L);
    private LyricTime end = new LyricTime(0L);

    /** 指向原文音节；翻译/音译行通过它与原行对齐（上游是 weak_ptr，Java 里普通引用即可） */
    private LyricSyl orig;

    /** 上游 {@code _is_text} */
    private boolean textNode;

    /** 上游 {@code _is_explicit}（{@code amll:obscene}） */
    private boolean explicit;

    /** 上游 {@code _is_phrase_start}（{@code amll:rubyPhraseStart}） */
    private boolean phraseStart;

    private final List<LyricSyl> ruby = new ArrayList<>();

    LyricSyl() {
    }

    /** 纯文本音节（对应上游 {@code fromText}） */
    public static LyricSyl fromText(final String text) {
        final LyricSyl syl = new LyricSyl();
        syl.textNode = true;
        syl.text = text == null ? "" : text;
        return syl;
    }

    /**
     * 对应上游 {@code LyricSyl::fromTTML}。文本节点走 {@link #fromText}；其余按
     * {@code tts:ruby="container"} 与否分成 ruby / 普通 span 两支。
     */
    public static LyricSyl fromTtml(final Node span) throws LyricParseException {
        if (span == null) {
            throw new LyricParseException(Status.INVALID_STRUCTURE, "null span node");
        }
        if (span.getNodeType() == Node.TEXT_NODE) {
            return fromText(DomUtils.childText(span));
        }

        final Element el = DomUtils.asElement(span);
        if (el == null) {
            throw new LyricParseException(Status.INVALID_STRUCTURE, "span node is not an element");
        }

        final LyricSyl syl = new LyricSyl();
        syl.textNode = false;

        if (DomUtils.hasAttr(el, "tts:ruby") && "container".equals(DomUtils.attr(el, "tts:ruby"))) {
            syl.phraseStart = DomUtils.hasAttr(el, "amll:rubyPhraseStart")
                    && "true".equals(DomUtils.attr(el, "amll:rubyPhraseStart"));

            final NodeList children = DomUtils.children(el);
            for (int i = 0; i < children.getLength(); ++i) {
                final Element child = DomUtils.asElement(children.item(i));
                if (child == null || !DomUtils.hasAttr(child, "tts:ruby")) {
                    continue;
                }
                final String rubyRole = DomUtils.attr(child, "tts:ruby");

                if ("base".equals(rubyRole)) {
                    syl.text = DomUtils.text(child);
                } else if ("textContainer".equals(rubyRole)) {
                    final NodeList rubyList = DomUtils.children(child);
                    for (int j = 0; j < rubyList.getLength(); ++j) {
                        final Element rubyEl = DomUtils.asElement(rubyList.item(j));
                        if (rubyEl == null || !"text".equals(DomUtils.attr(rubyEl, "tts:ruby"))) {
                            continue;
                        }
                        syl.ruby.add(fromRuby(rubyEl));
                    }
                    if (syl.ruby.isEmpty()) {
                        throw new LyricParseException(Status.INVALID_STRUCTURE, "ruby container without ruby text");
                    }
                    // 容器的起止取第一个/最后一个读音的时间
                    syl.begin = syl.ruby.get(0).begin;
                    syl.end = syl.ruby.get(syl.ruby.size() - 1).end;
                }
            }
            return syl;
        }

        syl.explicit = DomUtils.hasAttr(el, "amll:obscene")
                && "true".equals(DomUtils.attr(el, "amll:obscene"));
        syl.begin = LyricTime.parse(DomUtils.attr(el, "begin"));
        syl.end = LyricTime.parse(DomUtils.attr(el, "end"));
        syl.text = DomUtils.text(el);
        return syl;
    }

    /** 对应上游 {@code toQRC}：{@code text(begin,dur)}，dur 不小于 0 */
    public String toQrc() {
        return this.text + "(" + this.begin.millis() + "," + Math.max(0L, getDuration().millis()) + ")";
    }

    /** 对应上游 {@code toAMLL}：纯文本或 {@code <span begin end [obscene]>text</span>}（注音不体现） */
    public String toAmll() {
        if (isText()) {
            return TextUtils.toHtmlEscaped(this.text);
        }
        return "<span"
                + Xml.attr("begin", this.begin.toString(1))
                + Xml.attr("end", this.end.toString(1))
                + (this.explicit ? Xml.attr("amll:obscene", "true") : "")
                + ">" + TextUtils.toHtmlEscaped(this.text) + "</span>";
    }

    /** 对应上游 {@code toYRC}：{@code (begin,dur)text} */
    public String toYrc() {
        return "(" + this.begin.millis() + "," + Math.max(0L, getDuration().millis()) + ")" + this.text;
    }

    /** 对应上游 {@code toSPL}：文本直接输出，其它为 {@code <mm:ss.mmm>text} */
    public String toSpl() {
        return isText() ? this.text : "<" + this.begin.toString(true, false, true) + ">" + this.text;
    }

    /**
     * 对应上游 {@code toKRC(line_begin)}：{@code <相对开始,时长,0>文本}。
     *
     * <p>注意第一个分量是**相对行首**的毫秒偏移（上游 {@code _begin - line_begin}）。</p>
     */
    public String toKrc(final LyricTime lineBegin) {
        return "<" + this.begin.minus(lineBegin).millis() + ","
                + Math.max(0L, getDuration().millis()) + ",0>" + this.text;
    }

    /**
     * 对应上游 {@code toASS}：{@code {\k<cs>}} + 语义标记 + 原文。
     *
     * <p>标记规则（与上游一致）：文本音节且内容为空白 → 无标记（但仍有 {@code \k}）；
     * 其余文本音节 → {@code \-T}；时长 0 的音节 → {@code \-Z}。这两个"标记"不是合法的 ASS 标签，
     * 上游当语义标记用，此处原样保留。</p>
     */
    public String toAss() {
        // 注意：上游是 end/10 - begin/10（各自截断后相减）
        final long durationCs = this.end.millis() / 10 - this.begin.millis() / 10;
        final String marker = this.text.strip().isEmpty()
                ? ""
                : (isText() ? "\\-T" : (durationCs == 0 ? "\\-Z" : ""));
        return "{\\k" + Math.max(durationCs, 0L) + marker + "}" + this.text;
    }

    private static LyricSyl fromRuby(final Element el) throws LyricParseException {
        final LyricSyl syl = new LyricSyl();
        syl.text = DomUtils.text(el);
        try {
            syl.begin = LyricTime.parse(DomUtils.attr(el, "begin"));
            syl.end = LyricTime.parse(DomUtils.attr(el, "end"));
        } catch (final LyricParseException e) {
            // 上游此处把时间错误也归为 InvalidStructure
            throw new LyricParseException(Status.INVALID_STRUCTURE, "invalid ruby time", e);
        }
        return syl;
    }

    /** 对应上游 {@code toTTML} */
    public String toTtml(final boolean xmlns) {
        if (isText()) {
            return TextUtils.toHtmlEscaped(this.text);
        }

        if (this.ruby.isEmpty()) {
            return "<span"
                    + Xml.attr("begin", this.begin.toString(0, false, true))
                    + Xml.attr("end", this.end.toString(0, false, true))
                    + (this.explicit ? Xml.attr("amll:obscene", "true") : "")
                    + (xmlns ? Xml.attr("xmlns", Xml.TTML_NS) : "")
                    + ">" + TextUtils.toHtmlEscaped(this.text) + "</span>";
        }

        final String baseSpan = "<span" + Xml.attr("tts:ruby", "base") + ">"
                + TextUtils.toHtmlEscaped(this.text) + "</span>";
        final String textContainer = "<span" + Xml.attr("tts:ruby", "textContainer") + ">"
                + toRuby() + "</span>";

        return "<span" + Xml.attr("tts:ruby", "container")
                + (this.phraseStart ? Xml.attr("amll:rubyPhraseStart", "true") : "")
                + ">" + baseSpan + textContainer + "</span>";
    }

    private String toRuby() {
        final List<String> parts = new ArrayList<>(this.ruby.size());
        for (final LyricSyl syl : this.ruby) {
            parts.add("<span"
                    + Xml.attr("tts:ruby", "text")
                    + Xml.attr("begin", syl.begin.toString(0, false, true))
                    + Xml.attr("end", syl.end.toString(0, false, true))
                    + ">" + TextUtils.toHtmlEscaped(syl.text) + "</span>");
        }
        return String.join("", parts);
    }

    /** 上游 {@code isText()}：有原文音节时递归委托，否则按自身判定 */
    public boolean isText() {
        if (this.orig != null) {
            return this.orig.isText();
        }
        return this.textNode || this.text.strip().isEmpty();
    }

    public void setOrig(final LyricSyl orig) {
        this.orig = orig;
        if (orig != null) {
            this.begin = orig.begin;
            this.end = orig.end;
        }
    }

    public LyricSyl getOrig() {
        return this.orig;
    }

    public LyricTime getDuration() {
        return this.end.minus(this.begin);
    }

    public String getText() {
        return this.text;
    }

    public void setText(final String text) {
        this.text = text == null ? "" : text;
    }

    public boolean getIsText() {
        return this.textNode;
    }

    public void setIsText(final boolean isText) {
        this.textNode = isText;
    }

    public LyricTime getBegin() {
        return this.begin;
    }

    public void setBegin(final LyricTime begin) {
        this.begin = begin;
    }

    public LyricTime getEnd() {
        return this.end;
    }

    public void setEnd(final LyricTime end) {
        this.end = end;
    }

    public boolean getIsExplicit() {
        return this.explicit;
    }

    public List<LyricSyl> getRuby() {
        return this.ruby;
    }

    public void removeRuby() {
        this.ruby.clear();
    }

    /** 与上游 {@code operator==} 一致：text / begin / end / orig 同一性 / isText */
    @Override
    public boolean equals(final Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof LyricSyl other)) {
            return false;
        }
        return this.textNode == other.textNode
                && this.text.equals(other.text)
                && this.begin.equals(other.begin)
                && this.end.equals(other.end)
                && this.orig == other.orig;
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(this.text, this.begin, this.end, System.identityHashCode(this.orig), this.textNode);
    }

    @Override
    public String toString() {
        return "LyricSyl{" + this.text + " [" + this.begin + " -> " + this.end + "]}";
    }
}