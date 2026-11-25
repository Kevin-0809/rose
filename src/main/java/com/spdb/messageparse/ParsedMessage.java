package com.spdb.messageparse;

public record ParsedMessage(String tranSeqNo, String consumerSysId, String tranDate) {
    public ParsedMessage(String tranSeqNo, String consumerSysId) {
        this(tranSeqNo, consumerSysId, null);
    }
}
