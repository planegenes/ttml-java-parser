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

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * 歌词文档根，对应上游 {@code lyric_object/LyricObject}。
 *
 * <p>支持 TTML 歌词解析，并导出 TTML、AMLL、TXT、LRC、QRC、YRC、LYS、SPL、ASS 与 KRC 文本。
 * 模型可变，实例不保证线程安全。支持范围与接入方式见项目 README。</p>
 */
public final class LyricObject {

    /** 元数据键值对（保持插入序、可重复？上游是"去重"的 List） */
    public record LyricMeta(String key, String value) {
    }

    /** 歌曲分段：{@code <div>} 的行数与 {@code itunes:songPart} */
    public record SongPart(int count, String songPart) {
    }

    /**
     * 翻译表的键：语言 + 是否逐字（{@code type="replacement"}）。
     *
     * <p>上游是 {@code QMap<std::pair<QString,bool>, …>}，遍历按 (lang, isWord) 字典序。</p>
     */
    public record TranslationKey(String lang, boolean isWord) implements Comparable<TranslationKey> {
        @Override
        public int compareTo(final TranslationKey other) {
            final int byLang = this.lang.compareTo(other.lang);
            return byLang != 0 ? byLang : Boolean.compare(this.isWord, other.isWord);
        }
    }

    /** {@code (text for="Lx")} 里的括号提取规则：{@code [(（]+(.*?)[）)]+} */
    private static final Pattern PAIRS = Pattern.compile("[(（]+(.*?)[）)]+");

    private static final List<String> LATIN_SONG_WRITER_KEYS = List.of(
            "LYRIC", "LYRICS", "LYRICIST", "LYRICSAUTHOR", "LYRICSBY",
            "WORDS", "WORDSBY", "TEXTBY", "POEMBY", "COMPOSER");

    private static final List<String> CJK_SONG_WRITER_KEYS = List.of(
            "作词", "填词", "歌词", "创作者", "词",
            "作詞", "填詞", "歌詞", "詞曲", "詞", "創作者");

    private String lang = "";
    private final List<Agent> agents = new ArrayList<>();
    private final List<String> songWriters = new ArrayList<>();
    private final List<LyricMeta> metaData = new ArrayList<>();
    private final List<SongPart> songParts = new ArrayList<>();
    private final List<LyricLine> lines = new ArrayList<>();

    /** 翻译：{@code (lang, isWord)} -> (行 key -> 附加行) */
    private final TreeMap<TranslationKey, TreeMap<String, LyricTrans>> translation = new TreeMap<>();

    /** 音译：lang -> (行 key -> 附加行) */
    private final TreeMap<String, TreeMap<String, LyricTrans>> transliteration = new TreeMap<>();

    private boolean haveDuet;
    private boolean haveBg;
    private String leadingSilence = "";
    private String lyricOffset = "";

    private LyricObject() {
    }

    /**
     * 解析 TTML，<b>不</b>做预处理压缩（与上游 {@code fromTTML} 等价）。
     * 一般场景请用 {@link #parse(String)}。
     */
    public static LyricObject fromTtml(final String ttml) throws LyricParseException {
        if (ttml == null) {
            throw new LyricParseException(Status.INVALID_FORMAT, "null input");
        }

        final Document doc = DomUtils.parse(ttml.strip());
        final Element tt = doc.getDocumentElement();
        if (tt == null) {
            throw new LyricParseException(Status.INVALID_STRUCTURE, "no document element");
        }

        if (DomUtils.byTag(tt, "head").getLength() != 1
                || DomUtils.byTag(tt, "body").getLength() != 1
                || DomUtils.byTag(tt, "div").getLength() == 0
                || DomUtils.byTag(tt, "p").getLength() == 0) {
            throw new LyricParseException(Status.INVALID_STRUCTURE,
                    "expect exactly 1 head, 1 body, >=1 div and >=1 p");
        }

        final LyricObject obj = new LyricObject();
        obj.lang = DomUtils.hasAttr(tt, "xml:lang") ? DomUtils.attr(tt, "xml:lang") : "zh-Hans";

        // region agent
        final NodeList agentList = DomUtils.byTag(tt, "ttm:agent");
        for (int i = 0; i < agentList.getLength(); ++i) {
            final Element el = DomUtils.asElement(agentList.item(i));
            if (el == null) {
                continue;
            }
            try {
                obj.agents.add(Agent.fromTtml(el));
            } catch (final LyricParseException e) {
                // DELTA(安全化)：上游忽略 agent 的 InvalidStructure，但会把"默认构造的空 agent"
                // 塞进表里，后者参与对唱判定时会误判；这里直接跳过坏 agent。
                if (e.getStatus() == Status.INVALID_FORMAT) {
                    throw e;
                }
            }
        }
        // endregion

        // region 元数据
        final NodeList itunesMetadata = DomUtils.byTag(tt, "iTunesMetadata");
        if (itunesMetadata.getLength() > 0) {
            obj.leadingSilence = DomUtils.attr(DomUtils.asElement(itunesMetadata.item(0)), "leadingSilence");
        }

        final NodeList audioList = DomUtils.byTag(tt, "audio");
        if (audioList.getLength() > 0) {
            obj.lyricOffset = DomUtils.attr(DomUtils.asElement(audioList.item(0)), "lyricOffset");
        }

        final NodeList songwriterList = DomUtils.byTag(tt, "songwriter");
        for (int i = 0; i < songwriterList.getLength(); ++i) {
            final Element el = DomUtils.asElement(songwriterList.item(i));
            if (el != null) {
                obj.songWriters.add(DomUtils.text(el));
            }
        }

        final NodeList metaList = DomUtils.byTag(tt, "amll:meta");
        for (int i = 0; i < metaList.getLength(); ++i) {
            final Element el = DomUtils.asElement(metaList.item(i));
            if (el == null) {
                continue;
            }
            final String key = DomUtils.attr(el, "key");
            final String value = DomUtils.attr(el, "value");

            if ("SONGWRITER".equals(key.toUpperCase(Locale.ROOT))) {
                if (!obj.songWriters.contains(value)) {
                    obj.songWriters.add(value);
                }
                continue;
            }

            final LyricMeta meta = new LyricMeta(key, value);
            if (obj.metaData.contains(meta)) {
                continue;
            }
            obj.metaData.add(meta);
            if (isSongWriterKey(key) && !obj.songWriters.contains(value)) {
                obj.songWriters.add(value);
            }
        }
        // endregion

        // region 行
        final NodeList divList = DomUtils.byTag(tt, "div");
        for (int i = 0; i < divList.getLength(); ++i) {
            final Element div = DomUtils.asElement(divList.item(i));
            if (div == null) {
                continue;
            }

            String songPart = "";
            if (DomUtils.hasAttr(div, "itunes:songPart")) {
                songPart = DomUtils.attr(div, "itunes:songPart");
            } else if (DomUtils.hasAttr(div, "itunes:song-part")) {
                songPart = DomUtils.attr(div, "itunes:song-part");
            }

            final NodeList pList = DomUtils.byTag(div, "p");
            // DELTA(§8 F1)：上游把行数存成 uint8_t，>255 行/div 会溢出；这里用 int
            obj.songParts.add(new SongPart(pList.getLength(), songPart));

            for (int j = 0; j < pList.getLength(); ++j) {
                final Element p = DomUtils.asElement(pList.item(j));
                if (p == null) {
                    continue;
                }
                final LyricLine line = LyricLine.fromTtml(p, null, obj);
                if (line.getKey().isEmpty()) {
                    line.setKey("L" + (obj.lines.size() + 1));
                }
                line.trim();
                obj.lines.add(line);
                obj.haveBg |= line.haveBgLine();
            }
        }
        // endregion

        // region 对唱
        int groupCount = 0;
        for (final Agent agent : obj.agents) {
            if (agent.isGroup()) {
                ++groupCount;
            }
        }

        Agent firstPerson = null;
        Agent firstGroup = null;
        for (final Agent agent : obj.agents) {
            if (firstPerson == null && agent.isPerson()) {
                firstPerson = agent;
            }
            if (firstGroup == null && agent.isGroup()) {
                firstGroup = agent;
            }
        }
        String agentId = firstPerson != null
                ? firstPerson.getId()
                : (firstGroup != null ? firstGroup.getId() : "");

        boolean duetAgent = false;

        if (groupCount < 2) {
            // 经典对唱：两人交替
            for (final LyricLine line : obj.lines) {
                final String lineAgentId = line.getAgent();
                final Agent lineAgent = obj.findAgent(lineAgentId);

                if (lineAgent == null || lineAgent.isGroup()) {
                    line.setIsDuet(false);
                } else {
                    if (!agentId.equals(lineAgentId)) {
                        duetAgent = !duetAgent;
                        agentId = lineAgentId;
                    }
                    line.setIsDuet(duetAgent);
                }
                obj.haveDuet |= line.isDuet();
            }
        } else {
            // 复杂对唱：按出现顺序整体翻转
            for (final LyricLine line : obj.lines) {
                final String lineAgentId = line.getAgent();
                if (!agentId.equals(lineAgentId)) {
                    duetAgent = !duetAgent;
                    agentId = lineAgentId;
                }
                line.setIsDuet(duetAgent);
                obj.haveDuet |= duetAgent;
            }
        }
        // endregion

        // region 音译
        final NodeList transliterationList = DomUtils.byTag(tt, "transliteration");
        for (int i = 0; i < transliterationList.getLength(); ++i) {
            final Element transliterationEl = DomUtils.asElement(transliterationList.item(i));
            if (transliterationEl == null) {
                continue;
            }
            final String subLang = DomUtils.attr(transliterationEl, "xml:lang");
            final NodeList textList = DomUtils.byTag(transliterationEl, "text");

            for (int j = 0; j < textList.getLength(); ++j) {
                final Element text = DomUtils.asElement(textList.item(j));
                if (text == null) {
                    continue;
                }
                final String key = DomUtils.attr(text, "for");
                final LyricLine origLine = obj.findLineByKey(key);
                if (origLine == null) {
                    continue;
                }

                if (countElementChildren(text) == 0) {
                    // 逐行音译
                    final LyricTrans content = parseLineLevelTrans(text);
                    obj.transliteration.computeIfAbsent(subLang, k -> new TreeMap<>()).put(key, content);
                    origLine.appendSubLine(SubType.TRANSLITERATION, subLang, content);
                } else {
                    // 逐字音译
                    final LyricLine subLine = LyricLine.fromTtml(text, null, obj);
                    subLine.match(origLine);
                    final LyricTrans content = new LyricTrans.SyllableLine(subLine);
                    obj.transliteration.computeIfAbsent(subLang, k -> new TreeMap<>()).put(key, content);
                    origLine.appendSubLine(SubType.TRANSLITERATION, subLang, content);
                }
            }
        }
        // endregion

        // region 翻译
        final NodeList translationList = DomUtils.byTag(tt, "translation");
        for (int i = 0; i < translationList.getLength(); ++i) {
            final Element translationEl = DomUtils.asElement(translationList.item(i));
            if (translationEl == null) {
                continue;
            }
            final String subLang = DomUtils.attr(translationEl, "xml:lang");
            final String type = DomUtils.attr(translationEl, "type");
            final boolean isWord = "replacement".equals(type);
            final NodeList textList = DomUtils.byTag(translationEl, "text");

            final TreeMap<String, LyricTrans> langMap =
                    obj.translation.computeIfAbsent(new TranslationKey(subLang, isWord), k -> new TreeMap<>());

            for (int j = 0; j < textList.getLength(); ++j) {
                final Element text = DomUtils.asElement(textList.item(j));
                if (text == null) {
                    continue;
                }
                final String key = DomUtils.attr(text, "for");
                final LyricLine origLine = obj.findLineByKey(key);
                if (origLine == null) {
                    continue;
                }

                final LyricTrans content;
                if (isWord) {
                    final LyricLine subLine = LyricLine.fromTtml(text, null, obj);
                    subLine.match(origLine);
                    content = new LyricTrans.SyllableLine(subLine);
                } else {
                    content = parseLineLevelTrans(text);
                }
                langMap.put(key, content);
                origLine.appendSubLine(SubType.TRANSLATION, subLang, content);
            }
        }
        // endregion

        return obj;
    }

    /**
     * 推荐的解析入口：先做 TTML 压缩（去空白/拆无跨度 span），再解析。
     * 上游要求调用方自己先 {@code compressTtml}，这里收进一个方法。
     */
    public static LyricObject parse(final String ttml) throws LyricParseException {
        return fromTtml(TtmlCompressor.compressTtml(ttml));
    }

    /**
     * 逐行译文解析：{@code <text for="L1">主文本 <span ttm:role="x-bg">(背景)</span></text>}。
     * 主文本与括号内背景译文分开取（与上游 {@code pairs_reg} 行为一致）。
     */
    private static LyricTrans.LineText parseLineLevelTrans(final Element text) {
        final NodeList nodes = DomUtils.children(text);
        String first = DomUtils.childText(nodes.item(0));
        String second = null;

        final Matcher matcher = PAIRS.matcher(first);
        if (nodes.getLength() > 1) {
            second = TextUtils.normalizeBrackets(DomUtils.childText(nodes.item(1).getFirstChild()));
        } else if (matcher.find()) {
            second = matcher.group(1);
            first = first.substring(0, matcher.start()) + first.substring(matcher.end());
        }

        return new LyricTrans.LineText(first, second);
    }

    /** 统计 {@code <text>} 下非文本子元素数量（上游用 {@code ttm:role != "bg"} 过滤，保留其原样） */
    private static int countElementChildren(final Element text) {
        final NodeList nodes = DomUtils.children(text);
        int count = 0;
        for (int i = 0; i < nodes.getLength(); ++i) {
            final Node node = nodes.item(i);
            if (node.getNodeType() == Node.TEXT_NODE) {
                continue;
            }
            final Element el = DomUtils.asElement(node);
            if (el != null && !"bg".equals(DomUtils.attr(el, "ttm:role"))) {
                ++count;
            }
        }
        return count;
    }

    private static boolean isSongWriterKey(final String key) {
        final String normalized = key.toUpperCase(Locale.ROOT)
                .replace("_", "")
                .replace("-", "")
                .replace(" ", "");
        return LATIN_SONG_WRITER_KEYS.contains(normalized) || CJK_SONG_WRITER_KEYS.contains(key);
    }

    private Agent findAgent(final String id) {
        for (final Agent agent : this.agents) {
            if (agent.getId().equals(id)) {
                return agent;
            }
        }
        return null;
    }

    private LyricLine findLineByKey(final String key) {
        for (final LyricLine line : this.lines) {
            if (line.getKey().equals(key)) {
                return line;
            }
        }
        return null;
    }

    // region 导出

    /** 纯文本：各行音节文本以 {@code \n} 连接（末尾无换行，与上游一致） */
    public String toTxt() {
        final List<String> parts = new ArrayList<>(this.lines.size());
        for (final LyricLine line : this.lines) {
            parts.add(line.toTxt());
        }
        return String.join("\n", parts);
    }

    /**
     * 对应上游 {@code LyricObject::toLRC(extra)}：单串输出（主行 + 副行），不含 {@code [ti:]} 头。
     *
     * <p>副行（背景行 / 翻译 / 音译）不紧跟在自身行后，而是**攒到下一行前**插入：
     * 若与上一行结束时间间隔 >500ms 则用上一行 end，否则用当前行 begin；
     * 行间空白 >5000ms 时额外输出一个只有时间戳的空行。</p>
     */
    public String toLrc(final String extra) {
        final List<String> text = new ArrayList<>();
        final List<String> pending = new ArrayList<>();

        LyricTime lastEnd = this.lines.isEmpty() ? LyricTime.MIN : this.lines.get(0).getLineBegin();
        text.add("[00:00.00]");

        for (final LyricLine line : this.lines) {
            final long gap = line.getLineBegin().minus(lastEnd).millis();

            if (!pending.isEmpty()) {
                final LyricTime time = gap > 5000 ? lastEnd : line.getLineBegin();
                for (final String pendingLine : pending) {
                    text.add("[" + time.toString(true, true, true) + "]" + pendingLine);
                }
                pending.clear();
            }
            if (gap > 5000) {
                text.add("[" + lastEnd.toString(true, true, true) + "]");
            }

            final LyricLine.LineLrc lrc = line.toLrc(extra);
            text.add(lrc.original());
            pending.addAll(lrc.subLines());
            lastEnd = line.getLineEnd();
        }

        if (!this.lines.isEmpty()) {
            final LyricTime finalEnd = this.lines.get(this.lines.size() - 1).getLineEnd();
            for (final String pendingLine : pending) {
                text.add("[" + finalEnd.toString(true, true, true) + "]" + pendingLine);
            }
            text.add("[" + finalEnd.toString(true, true, true) + "]");
        }
        return String.join("\n", text);
    }

    /** LRC 头：{@code [ti:]} / {@code [ar:]} / {@code [al:]}，无对应元数据时为空串 */
    public String getLrcHead() {
        final List<String> ti = new ArrayList<>();
        final List<String> ar = new ArrayList<>();
        final List<String> al = new ArrayList<>();
        for (final LyricMeta meta : this.metaData) {
            switch (meta.key()) {
                case "musicName" -> ti.add(meta.value());
                case "artists" -> ar.add(meta.value());
                case "album" -> al.add(meta.value());
                default -> {
                }
            }
        }

        final List<String> text = new ArrayList<>(ti.size() + ar.size() + al.size());
        for (final String value : ti) {
            text.add("[ti:" + value + "]");
        }
        for (final String value : ar) {
            text.add("[ar:" + value + "]");
        }
        for (final String value : al) {
            text.add("[al:" + value + "]");
        }
        return String.join("\n", text);
    }

    /** QRC 三份输出：原文 / 翻译 / 音译（对应上游的 {@code tuple<orig,trans,roma>}） */
    public record QrcOutput(String original, String translation, String roma) {
    }

    /**
     * 对应上游 {@code toQRC(ts_lang, roma_lang)}。
     *
     * <p>翻译优先取“逐行”版本（副行形式），没有时取“逐字”版本（音节形式）；
     * 音译一律走逐行副行。空语言或无对应数据时该份输出为空串。</p>
     */
    public QrcOutput toQrc(final String tsLang, final String romaLang) {
        final List<String> origLines = new ArrayList<>(this.lines.size());
        for (final LyricLine line : this.lines) {
            origLines.add(line.toQrc());
        }

        String translationText = "";
        final TreeMap<String, LyricTrans> lineLevel = tsLang == null
                ? null : this.translation.get(new TranslationKey(tsLang, false));
        final TreeMap<String, LyricTrans> wordLevel = tsLang == null
                ? null : this.translation.get(new TranslationKey(tsLang, true));
        if (lineLevel != null) {
            translationText = getSubLrc(lineLevel);
        } else if (wordLevel != null) {
            translationText = getSubQrc(wordLevel);
        }

        String romaText = "";
        final TreeMap<String, LyricTrans> romaMap = romaLang == null
                ? null : this.transliteration.get(romaLang);
        if (romaMap != null) {
            romaText = getSubLrc(romaMap);
        }

        return new QrcOutput(getLrcHead() + "\n\n" + String.join("\n", origLines),
                translationText, romaText);
    }

    /** 逐行副行：{@code [mm:ss.mmm]文本}；逐字副行走 {@link LyricLine#toLrc()} */
    private String getSubLrc(final Map<String, LyricTrans> map) {
        final List<String> text = new ArrayList<>(map.size());

        for (final String key : sortedKeys(map)) {
            final LyricTrans content = map.get(key);

            if (content instanceof final LyricTrans.LineText lineText) {
                final LyricLine origLine = findLineByKey(key);
                if (origLine == null) {
                    continue; // DELTA(§8 F8)：上游此处解引用了 find_if 的 end()
                }
                text.add("[" + origLine.getInnerBegin().toString(true, false, true) + "]" + lineText.text());
                if (origLine.haveBgLine() && lineText.bgText() != null) {
                    text.add("[" + origLine.getBgLine().getInnerBegin().toString(true, false, true) + "]"
                            + lineText.bgText());
                }
            } else if (content instanceof final LyricTrans.SyllableLine syllableLine) {
                text.add(syllableLine.line().toLrc());
                if (syllableLine.line().haveBgLine()) {
                    text.add(syllableLine.line().getBgLine().toLrc());
                }
            }
        }

        return String.join("\n", text);
    }

    /** 逐字副行：{@code [begin,dur]…}（毫秒） */
    private String getSubQrc(final Map<String, LyricTrans> map) {
        final List<String> text = new ArrayList<>(map.size());

        for (final String key : sortedKeys(map)) {
            final LyricTrans content = map.get(key);

            if (content instanceof final LyricTrans.LineText lineText) {
                final LyricLine origLine = findLineByKey(key);
                if (origLine == null) {
                    continue;
                }
                text.add("[" + origLine.getInnerBegin().millis() + ","
                        + Math.max(0L, origLine.getInnerDuration().millis()) + "]" + lineText.text());
                if (origLine.haveBgLine() && lineText.bgText() != null) {
                    final LyricLine bg = origLine.getBgLine();
                    text.add("[" + bg.getInnerBegin().millis() + ","
                            + Math.max(0L, bg.getInnerDuration().millis()) + "]" + lineText.bgText());
                }
            } else if (content instanceof final LyricTrans.SyllableLine syllableLine) {
                text.add(syllableLine.line().toQrc());
            }
        }

        return String.join("\n", text);
    }

    private static List<String> sortedKeys(final Map<String, LyricTrans> map) {
        final List<String> keys = new ArrayList<>(map.keySet());
        keys.sort(TextUtils.BY_LENGTH_THEN_NATURAL);
        return keys;
    }

    /**
     * 双份输出，对应上游 {@code std::pair<QString, QString>}（即 {@code [orig_file, trans_file]}）。
     *
     * <p>{@link #toYrc(String)} 与 {@link #toLys(String)} 共用：两者都只返回这两份。
     * （QRC 是三份，另有 {@link QrcOutput}。）</p>
     */
    public record DualOutput(String original, String translation) {
    }

    /**
     * 对应上游 {@code toYRC(lang)}。注意：与 QRC 不同，逐行与逐字翻译**都**走 {@code getSubLrc}。
     */
    public DualOutput toYrc(final String lang) {
        final List<String> origText = new ArrayList<>(this.lines.size());
        for (final LyricLine line : this.lines) {
            origText.add(line.toYrc());
        }

        String translationText = "";
        final TreeMap<String, LyricTrans> lineLevel = lang == null
                ? null : this.translation.get(new TranslationKey(lang, false));
        final TreeMap<String, LyricTrans> wordLevel = lang == null
                ? null : this.translation.get(new TranslationKey(lang, true));
        if (lineLevel != null) {
            translationText = getSubLrc(lineLevel);
        } else if (wordLevel != null) {
            translationText = getSubLrc(wordLevel);
        }

        return new DualOutput(getLrcHead() + "\n\n" + String.join("\n", origText), translationText);
    }

    /**
     * 对应上游 {@code toLYS(lang)}：原文（带 {@code [ti:]} 头，逐行 {@code [property]字(begin,dur)…}）
     * 与翻译副文件。翻译优先取逐行版，否则取逐字版，均走 {@code getSubLrc}（与 YRC 相同）。
     */
    public DualOutput toLys(final String lang) {
        final List<String> origText = new ArrayList<>(this.lines.size());
        for (final LyricLine line : this.lines) {
            origText.add(line.toLys(lang, this.haveBg, this.haveDuet));
        }

        String translationText = "";
        final TreeMap<String, LyricTrans> lineLevel = lang == null
                ? null : this.translation.get(new TranslationKey(lang, false));
        final TreeMap<String, LyricTrans> wordLevel = lang == null
                ? null : this.translation.get(new TranslationKey(lang, true));
        if (lineLevel != null) {
            translationText = getSubLrc(lineLevel);
        } else if (wordLevel != null) {
            translationText = getSubLrc(wordLevel);
        }

        return new DualOutput(getLrcHead() + "\n\n" + String.join("\n", origText), translationText);
    }

    /** 对应上游 {@code toAMLL} */
    public String toAmll() {
        final List<String> metaDataList = new ArrayList<>(this.metaData.size() + this.songWriters.size());
        for (final LyricMeta meta : this.metaData) {
            metaDataList.add("<amll:meta" + Xml.attr("key", TextUtils.toHtmlEscaped(meta.key()))
                    + Xml.attr("value", TextUtils.toHtmlEscaped(meta.value())) + "/>");
        }
        for (final String writer : this.songWriters) {
            metaDataList.add("<amll:meta" + Xml.attr("key", "songWriter")
                    + Xml.attr("value", TextUtils.toHtmlEscaped(writer)) + "/>");
        }

        final List<String> lineTextList = new ArrayList<>(this.lines.size());
        for (final LyricLine line : this.lines) {
            lineTextList.add(line.toAmll());
        }

        return "<tt" + Xml.attr("xmlns", Xml.TTML_NS)
                + Xml.attr("xmlns:ttm", Xml.TTM_NS)
                + Xml.attr("xmlns:amll", Xml.AMLL_NS)
                + Xml.attr("xmlns:itunes", Xml.ITUNES_NS)
                + "><head><metadata><ttm:agent"
                + Xml.attr("type", "person") + Xml.attr("xml:id", "v1") + "/>"
                + (this.haveDuet ? "<ttm:agent" + Xml.attr("type", "other") + Xml.attr("xml:id", "v2") + "/>" : "")
                + String.join("", metaDataList)
                + "</metadata></head><body" + Xml.attr("dur", getDur().toString(1)) + "><div"
                + Xml.attr("begin", getStart().toString(1)) + Xml.attr("end", getDur().toString(1)) + ">"
                + String.join("", lineTextList)
                + "</div></body></tt>";
    }

    /**
     * 对应上游 {@code toSPL}：逐字行带 {@code [mm:ss.mmm]} 前缀，逐行译文原样输出。
     *
     * <p>上游会用 O(n²) 循环把“相邻且时间戳相同”的逐字行逐个 +1ms 错开，此处照拄。</p>
     */
    public String toSpl() {
        final List<LyricLine.SplEntry> list = new ArrayList<>(this.lines.size() * 3);
        for (final LyricLine line : this.lines) {
            list.addAll(line.toSpl());
        }

        for (int i = 0; i < list.size(); ++i) {
            final LyricLine.SplEntry entry = list.get(i);
            if (!entry.isWord()) {
                continue;
            }
            int offset = 0;
            for (int j = i + 1; j < list.size(); ++j) {
                final LyricLine.SplEntry other = list.get(j);
                if (other.isWord() && entry.time().equals(other.time())) {
                    list.set(j, new LyricLine.SplEntry(true, other.time().plus(++offset), other.text()));
                }
            }
        }

        final List<String> lrc = new ArrayList<>(list.size());
        for (final LyricLine.SplEntry entry : list) {
            lrc.add(entry.isWord()
                    ? "[" + entry.time().toString(true, false, true) + "]" + entry.text()
                    : entry.text());
        }

        return getLrcHead() + "\n\n" + String.join("\n", lrc);
    }

    /** 对应上游 {@code toASS()}，用默认 PlayRes（1920×1080） */
    public String toAss() {
        return toAss(AssOptions.DEFAULT);
    }

    /**
     * 对应上游 {@code toASS()}。
     *
     * <p>与上游的差异：上游用 {@code QGuiApplication::primaryScreen()->size()} 当 PlayRes，
     * 导致输出随机器变化；这里改为可传入的 {@link AssOptions}（默认 1920×1080，即上游无屏幕时的兜底值）。</p>
     */
    public String toAss(final AssOptions options) {
        final StringBuilder out = new StringBuilder(AssFormat.header(getTitle(),
                options.playResX(), options.playResY()));

        for (int i = 0; i < this.lines.size(); ++i) {
            if (i > 0) {
                out.append('\n');
            }
            out.append(this.lines.get(i).toAss());
        }
        return out.toString();
    }

    /**
     * 对应上游 {@code getSubKRC(role, lang)}：把逐行的 {@code ["…","…"]} 拼成一条
     * {@code {"language":0,"lyricContent":[…],"type":1|0}}。
     */
    public String getSubKrc(final SubType role, final String lang) {
        final List<String> content = new ArrayList<>(this.lines.size());
        for (final LyricLine line : this.lines) {
            content.add("[" + line.getSubKrc(role, lang) + "]");
        }
        return "{\"language\":0,\"lyricContent\":[" + String.join(",", content)
                + "],\"type\":" + (role == SubType.TRANSLATION ? 1 : 0) + "}";
    }

    /**
     * 对应上游 {@code toKRC(ts_lang, roma_lang)}：头部 + 逐行 KRC + {@code [language:base64]}。
     *
     * <p>已按参考输出修正（{@code OPEN-ISSUES.md} 问题 E）：上游把 {@code "],\"version\":1})"}
     * 当作一个元素再包一层，payload 尾部会多两个 {@code ')'} 并重复一段，结果不是合法 JSON；
     * 这里直接拼成合法 JSON：{@code {"content":[…条目…],"version":1}}。</p>
     */
    public String toKrc(final String tsLang, final String romaLang) {
        final List<String> subText = new ArrayList<>(2);

        final TreeMap<String, LyricTrans> lineLevel = tsLang == null
                ? null : this.translation.get(new TranslationKey(tsLang, false));
        final TreeMap<String, LyricTrans> wordLevel = tsLang == null
                ? null : this.translation.get(new TranslationKey(tsLang, true));
        if (lineLevel != null || wordLevel != null) {
            subText.add(getSubKrc(SubType.TRANSLATION, tsLang));
        }
        if (romaLang != null && this.transliteration.containsKey(romaLang)) {
            subText.add(getSubKrc(SubType.TRANSLITERATION, romaLang));
        }

        final String payload = "{\"content\":[" + String.join(",", subText) + "],\"version\":1}";
        final String base64 = Base64.getEncoder().encodeToString(payload.getBytes(StandardCharsets.UTF_8));

        String creator = "unknow";
        for (final LyricMeta meta : this.metaData) {
            if ("ttmlAuthorGithubLogin".equals(meta.key())) {
                creator = meta.value();
                break;
            }
        }

        final List<String> text = new ArrayList<>(this.lines.size());
        for (final LyricLine line : this.lines) {
            text.add(line.toKrc());
        }

        // 1.6.1 的两处修正：head 有内容才补换行；[qq:…] 不再把标签劈成两行
        final String head = getLrcHead();

        return (head.isEmpty() ? "" : head + "\n")
                + "[id:$00000000]\n"
                + "[sign:]\n"
                + "[qq:00000000]\n"
                + "[offset:0]\n"
                + "[by:" + creator + "]\n"
                + "[total:" + getDur().millis() + "]\n"
                + "[language:" + base64 + "]\n"
                + String.join("\n", text);
    }

    /** 翻译语言（按 selectLang 规则；无翻译时返回空串） */
    public String preferredTranslationLang() {
        return selectLangOfKeys(this.translation.keySet()).orElse("");
    }

    /** 音译语言（按 selectLang 规则；无音译时返回空串） */
    public String preferredTransliterationLang() {
        return selectLang(this.transliteration.keySet()).orElse("");
    }

    /** 对应上游 {@code toTTML} */
    public String toTtml() {
        final String agentText = joinAll(this.agents, Agent::toTtml);

        final StringBuilder metaText = new StringBuilder();
        for (final LyricMeta meta : this.metaData) {
            metaText.append("<amll:meta")
                    .append(Xml.attr("key", TextUtils.toHtmlEscaped(meta.key())))
                    .append(Xml.attr("value", TextUtils.toHtmlEscaped(meta.value())))
                    .append("/>");
        }

        final String translationText = buildTranslations();
        final String transliterationText = buildTransliterations();
        final String songWriterText = buildSongWriters();

        String itunesMetadata = "";
        if (!this.translation.isEmpty() || !this.transliteration.isEmpty() || !this.songWriters.isEmpty()) {
            itunesMetadata = "<iTunesMetadata" + Xml.attr("xmlns", Xml.ITUNES_NS)
                    + (this.leadingSilence.isEmpty() ? "" : Xml.attr("leadingSilence", this.leadingSilence))
                    + ">"
                    + translationText + songWriterText + transliterationText
                    // DELTA(§8 F2)：上游此处误把 leadingSilence 写进 lyricOffset，这里按语义修正
                    + (this.lyricOffset.isEmpty()
                    ? ""
                    : "<audio" + Xml.attr("lyricOffset", this.lyricOffset) + Xml.attr("role", "spatial") + "/>")
                    + "</iTunesMetadata>";
        }

        final StringBuilder lineText = new StringBuilder();
        int index = 0;
        for (final SongPart part : this.songParts) {
            final int count = part.count();
            // DELTA(安全化)：空 div / 越界分段直接跳过（上游此处索引会越界）
            if (count <= 0 || index + count > this.lines.size()) {
                continue;
            }
            final LyricLine first = this.lines.get(index);
            final LyricLine last = this.lines.get(index + count - 1);
            final boolean hasSongPartName = part.songPart() != null && !part.songPart().isEmpty();

            lineText.append("<div")
                    .append(Xml.attr("begin", first.getLineBegin().toString(0, false, true)))
                    .append(Xml.attr("end", last.getLineEnd().toString(0, false, true)))
                    .append(hasSongPartName || this.songParts.size() > 1
                            ? Xml.attr("itunes:songPart", hasSongPartName ? part.songPart() : "Verse")
                            : "")
                    .append(">");
            for (int i = 0; i < count; ++i) {
                lineText.append(this.lines.get(index++).toTtml());
            }
            lineText.append("</div>");
        }

        final String raw = "<tt" + Xml.attr("xmlns", Xml.TTML_NS)
                + Xml.attr("xmlns:amll", Xml.AMLL_NS)
                + Xml.attr("xmlns:itunes", Xml.ITUNES_NS)
                + Xml.attr("xmlns:ttm", Xml.TTM_NS)
                + Xml.attr("xmlns:tts", Xml.TTS_NS)
                + Xml.attr("itunes:timing", "Word")
                + Xml.attr("xml:lang", this.lang)
                + "><head><metadata>"
                + agentText + metaText + itunesMetadata
                + "</metadata></head><body"
                + Xml.attr("dur", getDur().toString(0, false, true))
                + ">" + lineText + "</body></tt>";

        // 与上游一致：把 2 个及以上连续空白折叠成一个空格
        return raw.replaceAll("\\s{2,}", " ").strip();
    }

    private String buildTranslations() {
        if (this.translation.isEmpty()) {
            return "<translations/>";
        }

        final StringBuilder out = new StringBuilder("<translations>");
        final List<TranslationKey> keys = new ArrayList<>(this.translation.keySet());

        // 选中的语言"移位到末尾"，与上游一致
        final Optional<String> chosenLang = selectLangOfKeys(keys);
        if (chosenLang.isPresent()) {
            final String chosen = chosenLang.get();
            final TranslationKey lineKey = new TranslationKey(chosen, false);
            final TranslationKey wordKey = new TranslationKey(chosen, true);
            if (keys.contains(lineKey)) {
                keys.remove(lineKey);
                keys.add(lineKey);
            }
            if (keys.contains(wordKey)) {
                keys.remove(wordKey);
                keys.add(wordKey);
            }
        }

        for (final TranslationKey key : keys) {
            out.append("<translation")
                    .append(Xml.attr("type", key.isWord() ? "replacement" : "subtitle"))
                    .append(Xml.attr("xml:lang", key.lang()))
                    .append(">");

            final TreeMap<String, LyricTrans> targetMap = this.translation.get(key);
            final List<String> targets = new ArrayList<>(targetMap.keySet());
            targets.sort(TextUtils.BY_LENGTH_THEN_NATURAL);

            for (final String target : targets) {
                final LyricTrans content = targetMap.get(target);

                if (key.isWord()) {
                    // DELTA(§8 F7)：上游直接 std::get<LyricLine>，类型不符会抛 bad_variant_access
                    if (content instanceof final LyricTrans.SyllableLine syllableLine) {
                        out.append("<text").append(Xml.attr("for", target)).append(">")
                                .append(syllableLine.line().toInnerTtml(true))
                                .append("</text>");
                    }
                    continue;
                }

                if (!(content instanceof final LyricTrans.LineText lineText)) {
                    continue;
                }
                if (lineText.text().isEmpty() && lineText.bgText() != null) {
                    continue;
                }
                out.append("<text").append(Xml.attr("for", target)).append(">")
                        .append(TextUtils.toHtmlEscaped(lineText.text()));
                if (lineText.bgText() != null) {
                    out.append(" <span")
                            .append(Xml.attr("xmlns:ttm", Xml.TTM_NS))
                            .append(Xml.attr("ttm:role", "x-bg"))
                            .append(Xml.attr("xmlns", Xml.TTML_NS))
                            .append(">(").append(TextUtils.toHtmlEscaped(lineText.bgText())).append(")</span>");
                }
                out.append("</text>");
            }
            out.append("</translation>");
        }

        out.append("</translations>");
        return out.toString();
    }

    private String buildTransliterations() {
        if (this.transliteration.isEmpty()) {
            return "<transliterations/>";
        }

        final StringBuilder out = new StringBuilder("<transliterations>");
        for (final Map.Entry<String, TreeMap<String, LyricTrans>> entry : this.transliteration.entrySet()) {
            out.append("<transliteration").append(Xml.attr("xml:lang", entry.getKey())).append(">");

            final List<String> targets = new ArrayList<>(entry.getValue().keySet());
            targets.sort(TextUtils.BY_LENGTH_THEN_NATURAL);

            for (final String target : targets) {
                final LyricTrans content = entry.getValue().get(target);

                if (content instanceof final LyricTrans.LineText lineText) {
                    if (lineText.text().isEmpty() && lineText.bgText() != null) {
                        continue;
                    }
                    out.append("<text").append(Xml.attr("for", target)).append(">")
                            .append(TextUtils.toHtmlEscaped(lineText.text()))
                            .append("</text>");
                    // 注意：与翻译不同，音译的背景行 span 落在 </text> 之后（上游如此，保持逐字节一致）
                    if (lineText.bgText() != null) {
                        out.append(" <span")
                                .append(Xml.attr("xmlns:ttm", Xml.TTM_NS))
                                .append(Xml.attr("ttm:role", "x-bg"))
                                .append(Xml.attr("xmlns", Xml.TTML_NS))
                                .append(">(").append(TextUtils.toHtmlEscaped(lineText.bgText())).append(")</span>");
                    }
                } else if (content instanceof final LyricTrans.SyllableLine syllableLine) {
                    out.append("<text").append(Xml.attr("for", target)).append(">")
                            .append(syllableLine.line().toInnerTtml(true))
                            .append("</text>");
                }
            }
            out.append("</transliteration>");
        }
        out.append("</transliterations>");
        return out.toString();
    }

    private String buildSongWriters() {
        if (this.songWriters.isEmpty()) {
            return "<songwriters/>";
        }
        final StringBuilder out = new StringBuilder("<songwriters>");
        for (final String writer : this.songWriters) {
            out.append("<songwriter>").append(TextUtils.toHtmlEscaped(writer)).append("</songwriter>");
        }
        out.append("</songwriters>");
        return out.toString();
    }

    // endregion

    // region 附加行回挂

    /** 接收行上报的附加行（对应上游 {@code LyricObject::appendSubLine}） */
    public void appendSubLine(final SubType role, final Map<String, LyricTrans> transMap, final String lineKey) {
        if (role == SubType.TRANSLATION) {
            // 注意：行内上报一律记为“逐行”分类；逐字翻译由翻译 region 另行写入
            for (final Map.Entry<String, LyricTrans> entry : transMap.entrySet()) {
                final String lang = entry.getKey();
                final TreeMap<String, LyricTrans> target =
                        this.translation.computeIfAbsent(new TranslationKey(lang, false), k -> new TreeMap<>());
                target.put(lineKey, entry.getValue());
            }
        } else {
            for (final Map.Entry<String, LyricTrans> entry : transMap.entrySet()) {
                this.transliteration.computeIfAbsent(entry.getKey(), k -> new TreeMap<>())
                        .put(lineKey, entry.getValue());
            }
        }
    }

    // endregion

    // region 查询

    private static <T> String joinAll(final List<T> items, final java.util.function.Function<T, String> mapper) {
        final List<String> parts = new ArrayList<>(items.size());
        for (final T item : items) {
            parts.add(mapper.apply(item));
        }
        return String.join("", parts);
    }

    private static Optional<String> selectLangOfKeys(final Collection<TranslationKey> keys) {
        final Set<String> langs = new LinkedHashSet<>();
        for (final TranslationKey key : keys) {
            langs.add(key.lang());
        }
        return selectLang(langs);
    }

    /** 与上游 {@code selectLang} 一致：优先 zh-Hans / zh-CN / zh-Hant，其次任意 zh*，最后取首个 */
    private static Optional<String> selectLang(final Collection<String> langs) {
        if (langs.contains("zh-Hans")) {
            return Optional.of("zh-Hans");
        }
        if (langs.contains("zh-CN")) {
            return Optional.of("zh-CN");
        }
        if (langs.contains("zh-Hant")) {
            return Optional.of("zh-Hant");
        }
        for (final String lang : langs) {
            if (lang.startsWith("zh")) {
                return Optional.of(lang);
            }
        }
        return langs.isEmpty() ? Optional.empty() : Optional.of(langs.iterator().next());
    }

    public String getLang() {
        return this.lang;
    }

    public List<Agent> getAgents() {
        return this.agents;
    }

    public List<LyricLine> getLines() {
        return this.lines;
    }

    public List<SongPart> getSongParts() {
        return this.songParts;
    }

    /** 原始元数据（lang -> 值列表，按 key 排序） */
    public TreeMap<String, List<String>> getMeta() {
        final TreeMap<String, List<String>> result = new TreeMap<>();
        for (final LyricMeta meta : this.metaData) {
            result.computeIfAbsent(meta.key(), k -> new ArrayList<>()).add(meta.value());
        }
        return result;
    }

    /** 预置元数据集（音乐平台常用字段） */
    public TreeMap<String, List<String>> getPresetMeta() {
        final List<String> presetKeys = List.of("ttmlAuthorGithubLogin", "musicName", "artists", "album",
                "ncmMusicId", "qqMusicId", "spotifyId", "appleMusicId", "isrc");
        final TreeMap<String, List<String>> result = new TreeMap<>();
        for (final LyricMeta meta : this.metaData) {
            if (presetKeys.contains(meta.key())) {
                result.computeIfAbsent(meta.key(), k -> new ArrayList<>()).add(meta.value());
            }
        }
        return result;
    }

    /** 预置之外的元数据（保持插入序） */
    public List<LyricMeta> getExtraMeta() {
        final List<String> presetKeys = List.of("musicName", "artists", "album", "ncmMusicId", "qqMusicId",
                "spotifyId", "appleMusicId", "isrc", "ttmlAuthorGithub", "ttmlAuthorGithubLogin");
        final List<LyricMeta> result = new ArrayList<>();
        for (final LyricMeta meta : this.metaData) {
            if (!presetKeys.contains(meta.key())) {
                result.add(meta);
            }
        }
        return result;
    }

    public List<String> getSongWriter() {
        return this.songWriters;
    }

    /** 取 {@code musicName}（可选后缀） */
    public String getTitle(final String postfix) {
        for (final LyricMeta meta : this.metaData) {
            if ("musicName".equals(meta.key())) {
                return meta.value() + (postfix == null || postfix.isEmpty() ? "" : "." + postfix);
            }
        }
        return "";
    }

    public String getTitle() {
        return getTitle("");
    }

    /** 全部附加语言（翻译 + 音译） */
    public List<String> getSubLangs() {
        final List<String> langs = new ArrayList<>(getTransLangs());
        langs.addAll(this.transliteration.keySet());
        return langs;
    }

    public List<String> getTransLangs() {
        final Set<String> langs = new LinkedHashSet<>();
        for (final TranslationKey key : this.translation.keySet()) {
            langs.add(key.lang());
        }
        return new ArrayList<>(langs);
    }

    public List<String> getRomaLangs() {
        return new ArrayList<>(this.transliteration.keySet());
    }

    public TreeMap<TranslationKey, TreeMap<String, LyricTrans>> getTranslation() {
        return this.translation;
    }

    public TreeMap<String, TreeMap<String, LyricTrans>> getTransliteration() {
        return this.transliteration;
    }

    /** 文档时长 = 所有行结束时间的最大值 */
    public LyricTime getDur() {
        LyricTime time = new LyricTime(0L);
        for (final LyricLine line : this.lines) {
            if (line.getLineEnd().compareTo(time) > 0) {
                time = line.getLineEnd();
            }
        }
        return time;
    }

    public LyricTime getStart() {
        if (this.lines.isEmpty()) {
            return LyricTime.MIN;
        }
        return this.lines.get(0).getBegin();
    }

    public boolean haveDuet() {
        return this.haveDuet;
    }

    public boolean haveBg() {
        return this.haveBg;
    }

    public boolean haveRoman() {
        return !this.transliteration.isEmpty();
    }

    public boolean haveTrans() {
        return !this.translation.isEmpty();
    }

    public String getLeadingSilence() {
        return this.leadingSilence;
    }

    public String getLyricOffset() {
        return this.lyricOffset;
    }

    public void removeRuby() {
        for (final LyricLine line : this.lines) {
            line.removeRuby();
        }
    }

    // endregion

    @Override
    public String toString() {
        return "LyricObject{lang=" + this.lang + ", lines=" + this.lines.size()
                + ", dur=" + getDur() + ", duet=" + this.haveDuet + ", bg=" + this.haveBg + "}";
    }
}