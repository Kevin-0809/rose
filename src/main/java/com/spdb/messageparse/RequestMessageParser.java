package com.spdb.messageparse;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
public class RequestMessageParser {
    private static final int SOP_TRAN_SEQ_OFFSET = 93;
    private static final int SOP_TRAN_SEQ_LENGTH = 12;
    private static final int SOP_TRAN_DATE_OFFSET = 105;
    private static final int SOP_TRAN_DATE_LENGTH = 8;

    private final com.fasterxml.jackson.core.JsonFactory jsonFactory;

    public RequestMessageParser() {
        this.jsonFactory = new com.fasterxml.jackson.databind.ObjectMapper().getFactory();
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
        String bodyTranDate = null;
        String headerTranDate = null;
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
                    bodyTranDate = values[2];
                } else if ("Header".equals(fieldName)) {
                    String[] values = parseJsonOuterHeader(parser);
                    headerTranSeqNo = values[0];
                    headerConsumerSysId = values[1];
                    headerTranDate = values[2];
                } else {
                    parser.skipChildren();
                }
            }
        }
        return requireValues(firstNonBlank(bodyTranSeqNo, headerTranSeqNo),
                firstNonBlank(bodyConsumerSysId, headerConsumerSysId), firstNonBlank(bodyTranDate, headerTranDate));
    }

    private String[] parseJsonOuterHeader(JsonParser parser) throws IOException {
        String tranSeqNo = null;
        String consumerSysId = null;
        String tranDate = null;
        if (parser.currentToken() != JsonToken.START_OBJECT) {
            parser.skipChildren();
            return new String[]{null, null, null};
        }
        while (parser.nextToken() != JsonToken.END_OBJECT) {
            String fieldName = parser.currentName();
            parser.nextToken();
            if ("ReqHeader".equals(fieldName)) {
                String[] values = parseJsonHeader(parser);
                tranSeqNo = values[0];
                consumerSysId = values[1];
                tranDate = values[2];
            } else {
                parser.skipChildren();
            }
        }
        return new String[]{tranSeqNo, consumerSysId, tranDate};
    }

    private String[] parseJsonBody(JsonParser parser) throws IOException {
        String tranSeqNo = null;
        String consumerSysId = null;
        String tranDate = null;
        if (parser.currentToken() != JsonToken.START_OBJECT) {
            parser.skipChildren();
            return new String[]{null, null, null};
        }
        while (parser.nextToken() != JsonToken.END_OBJECT) {
            String fieldName = parser.currentName();
            parser.nextToken();
            if ("ReqSvcHeader".equals(fieldName)) {
                String[] values = parseJsonHeader(parser);
                tranSeqNo = values[0];
                consumerSysId = values[1];
                tranDate = values[2];
            } else {
                parser.skipChildren();
            }
        }
        return new String[]{tranSeqNo, consumerSysId, tranDate};
    }

    private String[] parseJsonHeader(JsonParser parser) throws IOException {
        String tranSeqNo = null;
        String consumerSysId = null;
        String tranDate = null;
        if (parser.currentToken() != JsonToken.START_OBJECT) {
            parser.skipChildren();
            return new String[]{null, null, null};
        }
        while (parser.nextToken() != JsonToken.END_OBJECT) {
            String fieldName = parser.currentName();
            parser.nextToken();
            if ("TranSeqNo".equals(fieldName) || "tranSeqNo".equals(fieldName)) {
                tranSeqNo = parser.getValueAsString();
            } else if ("ConsumerId".equals(fieldName) || "consumerId".equals(fieldName)) {
                consumerSysId = parser.getValueAsString();
            } else if ("TranDate".equals(fieldName) || "tranDate".equals(fieldName)) {
                tranDate = parser.getValueAsString();
            } else {
                parser.skipChildren();
            }
        }
        return new String[]{tranSeqNo, consumerSysId, tranDate};
    }

    private ParsedMessage parseSoap(byte[] message) {
        String text = new String(message, StandardCharsets.UTF_8);
        String body = xmlElement(text, "Body");
        String header = xmlElement(text, "Header");
        String businessHeader = xmlElement(body == null ? text : body, "ReqSvcHeader");
        String outerHeader = xmlElement(header == null ? text : header, "ReqHeader");
        String primary = businessHeader == null ? body : businessHeader;
        String fallback = outerHeader == null ? header : outerHeader;
        if (primary == null && fallback == null) {
            primary = text;
        }
        return requireValues(firstNonBlank(xmlField(primary, "TranSeqNo", "tranSeqNo"),
                        xmlField(fallback, "TranSeqNo", "tranSeqNo")),
                firstNonBlank(xmlField(primary, "ConsumerId", "consumerId"),
                        xmlField(fallback, "ConsumerId", "consumerId")),
                firstNonBlank(xmlField(primary, "TranDate", "tranDate"),
                        xmlField(fallback, "TranDate", "tranDate")));
    }

    private String xmlField(String text, String name, String alternateName) {
        return firstNonBlank(xmlElement(text, name), xmlElement(text, alternateName));
    }

    private String xmlElement(String text, String name) {
        if (text == null) {
            return null;
        }
        Matcher matcher = Pattern.compile("<((?:[A-Za-z_][A-Za-z0-9_.-]*:)?" + name
                + ")(?:\\s[^>]*|)>(.*?)</\\1\\s*>", Pattern.DOTALL).matcher(text);
        return matcher.find() ? matcher.group(2) : null;
    }

    private ParsedMessage parseSop(byte[] message) {
        if (message.length < SOP_TRAN_SEQ_OFFSET + SOP_TRAN_SEQ_LENGTH) {
            throw new MessageParseException("SOP报文长度不足，无法读取TranSeqNo");
        }
        String tranSeqNo = new String(message, SOP_TRAN_SEQ_OFFSET, SOP_TRAN_SEQ_LENGTH, StandardCharsets.US_ASCII);
        if (tranSeqNo.isBlank()) {
            throw new MessageParseException("SOP报文TranSeqNo为空");
        }
        String tranDate = null;
        if (message.length >= SOP_TRAN_DATE_OFFSET + SOP_TRAN_DATE_LENGTH) {
            String value = new String(message, SOP_TRAN_DATE_OFFSET, SOP_TRAN_DATE_LENGTH,
                    StandardCharsets.US_ASCII).trim();
            if (!value.isEmpty()) {
                tranDate = value;
            }
        }
        return new ParsedMessage(tranSeqNo, tranSeqNo.substring(0, 3), tranDate);
    }

    private ParsedMessage requireValues(String tranSeqNo, String consumerSysId, String tranDate) {
        if (consumerSysId == null || consumerSysId.isBlank()) {
            throw new MessageParseException("报文中缺少业务头ConsumerId");
        }
        String sequence = tranSeqNo == null || tranSeqNo.isBlank() ? null : tranSeqNo.trim();
        String date = tranDate == null || tranDate.isBlank() ? null : tranDate.trim();
        return new ParsedMessage(sequence, consumerSysId.trim(), date);
    }

    private String firstNonBlank(String primary, String fallback) {
        return primary == null || primary.isBlank() ? fallback : primary;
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
