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

import java.io.IOException;
import java.io.StringReader;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;

/**
 * DOM 助手层。上游用 QDom，Java 侧用 JAXP DOM，差异集中在两处：
 * <ul>
 *   <li>属性访问：上游全程使用带前缀的字面名（{@code ttm:role}、{@code tts:ruby}、{@code xml:lang}）；</li>
 *   <li>空白节点：上游要求保留仅空白文本节点（Java DOM 默认即如此，勿开启忽略空白）。</li>
 * </ul>
 */
final class DomUtils {

    private DomUtils() {
    }

    /** 解析 XML。<b>不</b>开启 DTD/外部实体（安全默认），不验证，保留空白文本节点。 */
    static Document parse(final String xml) throws LyricParseException {
        try {
            final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setValidating(false);
            setFeatureQuietly(factory, XMLConstants.FEATURE_SECURE_PROCESSING, true);
            setAttributeQuietly(factory, XMLConstants.ACCESS_EXTERNAL_DTD, "");
            setAttributeQuietly(factory, XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");

            final DocumentBuilder builder = factory.newDocumentBuilder();
            builder.setErrorHandler(new ErrorHandler());

            return builder.parse(new InputSource(new StringReader(xml)));
        } catch (final ParserConfigurationException | SAXException | IOException e) {
            throw new LyricParseException(Status.INVALID_FORMAT, e.getMessage(), e);
        }
    }

    private static void setFeatureQuietly(final DocumentBuilderFactory factory, final String name, final boolean value) {
        try {
            factory.setFeature(name, value);
        } catch (final ParserConfigurationException ignored) {
            // 平台不支持该特性时忽略
        }
    }

    private static void setAttributeQuietly(final DocumentBuilderFactory factory, final String name, final Object value) {
        try {
            factory.setAttribute(name, value);
        } catch (final IllegalArgumentException ignored) {
            // 平台不支持该属性时忽略
        }
    }

    /** 任何 XML 警告/错误都视为致命（对应 QDomDocument::setContent 返回 false） */
    private static final class ErrorHandler implements org.xml.sax.ErrorHandler {
        @Override
        public void warning(final SAXParseException exception) {
            // 忽略警告
        }

        @Override
        public void error(final SAXParseException exception) throws SAXException {
            throw exception;
        }

        @Override
        public void fatalError(final SAXParseException exception) throws SAXException {
            throw exception;
        }
    }

    /** 属性值；缺失返回空串（对应 QDomElement::attribute 的默认行为） */
    static String attr(final Element el, final String qname) {
        if (el == null || qname == null || qname.isEmpty()) {
            return "";
        }
        if (el.hasAttribute(qname)) {
            return el.getAttribute(qname);
        }
        final int colon = qname.indexOf(':');
        if (colon > 0) {
            final String prefix = qname.substring(0, colon);
            final String local = qname.substring(colon + 1);
            String ns = el.lookupNamespaceURI(prefix);
            if (ns != null && el.hasAttributeNS(ns, local)) {
                return el.getAttributeNS(ns, local);
            }
            ns = el.lookupNamespaceURI(null);
            if (ns != null && el.hasAttributeNS(ns, local)) {
                return el.getAttributeNS(ns, local);
            }
        }
        return "";
    }

    /** 属性是否存在（注意：存在但值为空也算存在） */
    static boolean hasAttr(final Element el, final String qname) {
        if (el == null || qname == null || qname.isEmpty()) {
            return false;
        }
        if (el.hasAttribute(qname)) {
            return true;
        }
        final int colon = qname.indexOf(':');
        if (colon > 0) {
            final String prefix = qname.substring(0, colon);
            final String local = qname.substring(colon + 1);
            String ns = el.lookupNamespaceURI(prefix);
            if (ns != null && el.hasAttributeNS(ns, local)) {
                return true;
            }
            ns = el.lookupNamespaceURI(null);
            return ns != null && el.hasAttributeNS(ns, local);
        }
        return false;
    }

    /** 节点的 nodeValue，null 归一为空串（上游 QString 也是空而非 null） */
    static String childText(final Node node) {
        if (node == null) {
            return "";
        }
        final String value = node.getNodeValue();
        return value == null ? "" : value;
    }

    /** 元素内全部后代文本（对应 QDomElement::text） */
    static String text(final Element el) {
        if (el == null) {
            return "";
        }
        final String value = el.getTextContent();
        return value == null ? "" : value;
    }

    static NodeList children(final Node node) {
        return node.getChildNodes();
    }

    /** 递归取后代元素（对应 QDomElement::elementsByTagName） */
    static NodeList byTag(final Element el, final String name) {
        return el.getElementsByTagName(name);
    }

    static boolean isElement(final Node node) {
        return node != null && node.getNodeType() == Node.ELEMENT_NODE;
    }

    static Element asElement(final Node node) {
        return isElement(node) ? (Element) node : null;
    }
}