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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * {@code ttm:agent}，对应上游 {@code utils/Agent}。
 */
public final class Agent {

    /** 对应上游 {@code Agent::AgentType} */
    public enum AgentType {
        PERSON("person"),
        GROUP("group"),
        OTHER("other"),
        CHARACTER("character"),
        ORGANIZATION("organization");

        private final String name;

        AgentType(final String name) {
            this.name = name;
        }

        public String ttmlName() {
            return this.name;
        }
    }

    /** 对应上游 {@code Agent::NameType} */
    public enum NameType {
        FULL("full"),
        FAMILY("family"),
        GIVEN("given"),
        ALIAS("alias"),
        OTHER("other");

        private final String name;

        NameType(final String name) {
            this.name = name;
        }

        public String ttmlName() {
            return this.name;
        }
    }

    public record AgentName(NameType type, String text) {
    }

    private static final Map<String, AgentType> TYPE_BY_NAME;
    private static final Map<String, NameType> NAME_TYPE_BY_NAME;

    static {
        final Map<String, AgentType> types = new LinkedHashMap<>();
        for (final AgentType type : AgentType.values()) {
            types.put(type.ttmlName(), type);
        }
        TYPE_BY_NAME = Map.copyOf(types);

        final Map<String, NameType> nameTypes = new LinkedHashMap<>();
        for (final NameType type : NameType.values()) {
            nameTypes.put(type.ttmlName(), type);
        }
        NAME_TYPE_BY_NAME = Map.copyOf(nameTypes);
    }

    private AgentType type = AgentType.PERSON;
    private String id = "";
    private final List<AgentName> names = new ArrayList<>();

    Agent() {
    }

    public AgentType getType() {
        return this.type;
    }

    public String getId() {
        return this.id;
    }

    public List<AgentName> getName() {
        return this.names;
    }

    public boolean isPerson() {
        return this.type == AgentType.PERSON;
    }

    public boolean isGroup() {
        return this.type == AgentType.GROUP;
    }

    /** 对应上游 {@code Agent::fromTTML}：要求 {@code type} 与 {@code xml:id} 同时存在且 type 可识别 */
    public static Agent fromTtml(final Element el) throws LyricParseException {
        if (el == null || !DomUtils.hasAttr(el, "type") || !DomUtils.hasAttr(el, "xml:id")) {
            throw new LyricParseException(Status.INVALID_STRUCTURE, "ttm:agent lacks type/xml:id");
        }

        final String typeName = DomUtils.attr(el, "type").toLowerCase(Locale.ROOT);
        final AgentType agentType = TYPE_BY_NAME.get(typeName);
        if (agentType == null) {
            throw new LyricParseException(Status.INVALID_STRUCTURE, "unknown ttm:agent type: " + typeName);
        }

        final Agent agent = new Agent();
        agent.type = agentType;
        agent.id = DomUtils.attr(el, "xml:id");

        final NodeList nameList = DomUtils.byTag(el, "ttm:name");
        for (int i = 0; i < nameList.getLength(); ++i) {
            final Element name = DomUtils.asElement(nameList.item(i));
            if (name == null) {
                continue;
            }
            final String nameTypeName = DomUtils.attr(name, "type").toLowerCase(Locale.ROOT);
            // 上游用 operator[] 查表：未知类型会退化为默认值（枚举 0 = FULL），此处保持一致
            final NameType nameType = NAME_TYPE_BY_NAME.getOrDefault(nameTypeName, NameType.FULL);
            agent.names.add(new AgentName(nameType, DomUtils.text(name)));
        }

        return agent;
    }

    /** 对应上游 {@code Agent::toTTML} */
    public String toTtml() {
        final List<String> agentNames = new ArrayList<>();
        for (final AgentName name : this.names) {
            agentNames.add(String.format(Locale.ROOT, "<ttm:name type=\"%s\">%s</ttm:name>",
                    name.type().ttmlName(),
                    TextUtils.toHtmlEscaped(name.text())));
        }

        return String.format(Locale.ROOT, "<ttm:agent type=\"%s\" xml:id=\"%s\"%s",
                this.type.ttmlName(),
                this.id,
                agentNames.isEmpty() ? "/>" : ">" + String.join("", agentNames) + "</ttm:agent>");
    }
}