package com.spdb.messageparse;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.springframework.stereotype.Component;

@Component
public class RequestMessageParser {
    private static final int SOP_TRAN_SEQ_OFFSET = 93;
    private static final int SOP_TRAN_SEQ_LENGTH = 12;

    private final com.fasterxml.jackson.core.JsonFactory jsonFactory;
    private final XMLInputFactory xmlInputFactory;

    public RequestMessageParser() {
        this.jsonFactory = new com.fasterxml.jackson.databind.ObjectMapper().getFactory();
        this.xmlInputFactory = XMLInputFactory.newFactory();
        disableXmlExternalEntities(xmlInputFactory);
    }

    public ParsedMessage parse(String messageType, byte[] message) {
        if (message == null) {
            throw new MessageParseException("报文为空");
        }
        String type = messageType == null ? "" : messageType.trim().toLowerCase(Locale.ROOT);
        try {
            return switch (type) {
                case "bzjson", "json" -> parseJson(message);
                case "soap" -> parseSoap(message);
                case "sop", "sop2cbsp" -> parseSop(message);
                default -> throw new MessageParseException("不支持的报文类型: " + messageType);
            };
        } catch (MessageParseException e) {
            throw e;
        } catch (Exception e) {
            throw new MessageParseException("报文解析失败: " + e.getMessage(), e);
        }
    }

    private ParsedMessage parseJson(byte[] message) throws IOException {
        String bodyTranSeqNo = null;
        String bodyConsumerSysId = null;
        String headerTranSeqNo = null;
        String headerConsumerSysId = null;
        try (JsonParser parser = jsonFactory.createParser(message)) {
            if (parser.nextToken() != JsonToken.START_OBJECT) {
                throw new MessageParseException("BZJSON根节点不是对象");
            }
            while (parser.nextToken() != JsonToken.END_OBJECT) {
                String fieldName = parser.currentName();
                parser.nextToken();
                if ("Body".equals(fieldName)) {
                    String[] values = parseJsonBody(parser);
                    bodyTranSeqNo = values[0];
                    bodyConsumerSysId = values[1];
                } else if ("Header".equals(fieldName)) {
                    String[] values = parseJsonOuterHeader(parser);
                    headerTranSeqNo = values[0];
                    headerConsumerSysId = values[1];
                } else {
                    parser.skipChildren();
                }
            }
        }
        return requireValues(firstNonBlank(bodyTranSeqNo, headerTranSeqNo),
                firstNonBlank(bodyConsumerSysId, headerConsumerSysId));
    }

    private String[] parseJsonOuterHeader(JsonParser parser) throws IOException {
        String tranSeqNo = null;
        String consumerSysId = null;
        if (parser.currentToken() != JsonToken.START_OBJECT) {
            parser.skipChildren();
            return new String[]{null, null};
        }
        while (parser.nextToken() != JsonToken.END_OBJECT) {
            String fieldName = parser.currentName();
            parser.nextToken();
            if ("ReqHeader".equals(fieldName)) {
                String[] values = parseJsonHeader(parser);
                tranSeqNo = values[0];
                consumerSysId = values[1];
            } else {
                parser.skipChildren();
            }
        }
        return new String[]{tranSeqNo, consumerSysId};
    }

    private String[] parseJsonBody(JsonParser parser) throws IOException {
        String tranSeqNo = null;
        String consumerSysId = null;
        if (parser.currentToken() != JsonToken.START_OBJECT) {
            parser.skipChildren();
            return new String[]{null, null};
        }
        while (parser.nextToken() != JsonToken.END_OBJECT) {
            String fieldName = parser.currentName();
            parser.nextToken();
            if ("ReqSvcHeader".equals(fieldName)) {
                String[] values = parseJsonHeader(parser);
                tranSeqNo = values[0];
                consumerSysId = values[1];
            } else {
                parser.skipChildren();
            }
        }
        return new String[]{tranSeqNo, consumerSysId};
    }

    private String[] parseJsonHeader(JsonParser parser) throws IOException {
        String tranSeqNo = null;
        String consumerSysId = null;
        if (parser.currentToken() != JsonToken.START_OBJECT) {
            parser.skipChildren();
            return new String[]{null, null};
        }
        while (parser.nextToken() != JsonToken.END_OBJECT) {
            String fieldName = parser.currentName();
            parser.nextToken();
            if ("TranSeqNo".equals(fieldName) || "tranSeqNo".equals(fieldName)) {
                tranSeqNo = parser.getValueAsString();
            } else if ("ConsumerId".equals(fieldName) || "consumerId".equals(fieldName)) {
                consumerSysId = parser.getValueAsString();
            } else {
                parser.skipChildren();
            }
        }
        return new String[]{tranSeqNo, consumerSysId};
    }

    private ParsedMessage parseSoap(byte[] message) throws XMLStreamException, IOException {
        String bodyTranSeqNo = null;
        String bodyConsumerSysId = null;
        String headerTranSeqNo = null;
        String headerConsumerSysId = null;
        int depth = 0;
        int bodyHeaderDepth = -1;
        int outerHeaderDepth = -1;
        try (ByteArrayInputStream input = new ByteArrayInputStream(message)) {
            XMLStreamReader reader = xmlInputFactory.createXMLStreamReader(input, StandardCharsets.UTF_8.name());
            while (reader.hasNext()) {
                int event = reader.next();
                if (event == XMLStreamConstants.START_ELEMENT) {
                    depth++;
                    String localName = reader.getLocalName();
                    if ("ReqSvcHeader".equals(localName)) {
                        bodyHeaderDepth = depth;
                    } else if ("ReqHeader".equals(localName)) {
                        outerHeaderDepth = depth;
                    } else if (bodyHeaderDepth > 0 && depth == bodyHeaderDepth + 1
                            && ("TranSeqNo".equals(localName) || "tranSeqNo".equals(localName))) {
                        bodyTranSeqNo = reader.getElementText();
                        depth--;
                    } else if (bodyHeaderDepth > 0 && depth == bodyHeaderDepth + 1
                            && ("ConsumerId".equals(localName) || "consumerId".equals(localName))) {
                        bodyConsumerSysId = reader.getElementText();
                        depth--;
                    } else if (outerHeaderDepth > 0 && depth == outerHeaderDepth + 1
                            && ("TranSeqNo".equals(localName) || "tranSeqNo".equals(localName))) {
                        headerTranSeqNo = reader.getElementText();
                        depth--;
                    } else if (outerHeaderDepth > 0 && depth == outerHeaderDepth + 1
                            && ("ConsumerId".equals(localName) || "consumerId".equals(localName))) {
                        headerConsumerSysId = reader.getElementText();
                        depth--;
                    }
                } else if (event == XMLStreamConstants.END_ELEMENT) {
                    depth--;
                }
            }
            reader.close();
        }
        return requireValues(firstNonBlank(bodyTranSeqNo, headerTranSeqNo),
                firstNonBlank(bodyConsumerSysId, headerConsumerSysId));
    }

    private ParsedMessage parseSop(byte[] message) {
        if (message.length < SOP_TRAN_SEQ_OFFSET + SOP_TRAN_SEQ_LENGTH) {
            throw new MessageParseException("SOP报文长度不足，无法读取TranSeqNo");
        }
        String tranSeqNo = new String(message, SOP_TRAN_SEQ_OFFSET, SOP_TRAN_SEQ_LENGTH, StandardCharsets.US_ASCII);
        if (tranSeqNo.isBlank()) {
            throw new MessageParseException("SOP报文TranSeqNo为空");
        }
        return new ParsedMessage(tranSeqNo, tranSeqNo.substring(0, 3));
    }

    private ParsedMessage requireValues(String tranSeqNo, String consumerSysId) {
        if (tranSeqNo == null || tranSeqNo.isBlank()) {
            throw new MessageParseException("报文中缺少业务头TranSeqNo");
        }
        if (consumerSysId == null || consumerSysId.isBlank()) {
            throw new MessageParseException("报文中缺少业务头ConsumerId");
        }
        return new ParsedMessage(tranSeqNo.trim(), consumerSysId.trim());
    }

    private String firstNonBlank(String primary, String fallback) {
        return primary == null || primary.isBlank() ? fallback : primary;
    }

    private void disableXmlExternalEntities(XMLInputFactory factory) {
        setXmlProperty(factory, XMLInputFactory.SUPPORT_DTD, false);
        setXmlProperty(factory, "javax.xml.stream.isSupportingExternalEntities", false);
        setXmlProperty(factory, "javax.xml.stream.isReplacingEntityReferences", false);
    }

    private void setXmlProperty(XMLInputFactory factory, String property, Object value) {
        try {
            factory.setProperty(property, value);
        } catch (IllegalArgumentException ignored) {
            // Provider-specific optional property.
        }
    }

    public static class MessageParseException extends RuntimeException {
        public MessageParseException(String message) {
            super(message);
        }

        public MessageParseException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
