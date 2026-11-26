package com.spdb.messageparse;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MessageParserTest {

    private final RequestMessageParser parser = new RequestMessageParser();

    @ParameterizedTest
    @ValueSource(strings = {"", "d:", "s:"})
    void extractsSoapDateWithMalformedNamespaceDeclarations(String prefix) {
        String message = "<soap:Envelope xmlns:soap=\"soap\"xmlns:s=\"service\">"
                + "<Header><ReqHeader><TranDate>19990101</TranDate></ReqHeader></Header>"
                + "<Body><ReqSvcHeader><ConsumerId>0202</ConsumerId><" + prefix
                + "TranDate> 20140822 </" + prefix + "TranDate></ReqSvcHeader></Body></soap:Envelope>";
        assertThat(parser.parse("soap", message.getBytes(StandardCharsets.UTF_8)).tranDate()).isEqualTo("20140822");
    }

    @ParameterizedTest
    @ValueSource(strings = {"soap", "bzjson"})
    void extractsDateWithPerFieldHeaderFallback(String type) {
        String message = type.equals("soap")
                ? "<Header><ReqHeader><TranDate>20261126</TranDate></ReqHeader></Header><Body><ReqSvcHeader><TranDate> </TranDate><ConsumerId>0202</ConsumerId></ReqSvcHeader></Body>"
                : "{\"Header\":{\"ReqHeader\":{\"TranDate\":\"20261126\"}},\"Body\":{\"ReqSvcHeader\":{\"TranDate\":\" \",\"ConsumerId\":\"0202\"}}}";
        assertThat(parser.parse(type, message.getBytes(StandardCharsets.UTF_8)).tranDate()).isEqualTo("20261126");
    }

    @Test
    void prefersJsonBodyDate() {
        String message = "{\"Header\":{\"ReqHeader\":{\"TranDate\":\"19990101\"}},\"Body\":{\"ReqSvcHeader\":{\"TranDate\":\" 20261126 \",\"ConsumerId\":\"0202\"}}}";
        assertThat(parser.parse("bzjson", message.getBytes(StandardCharsets.UTF_8)).tranDate()).isEqualTo("20261126");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "<s:TranSeqNo> </s:TranSeqNo>"})
    void allowsMissingOrBlankSoapSequence(String sequence) {
        String message = "<soap:Body><s:ReqSvcHeader>" + sequence
                + "<d:ConsumerId>0202</d:ConsumerId></s:ReqSvcHeader></soap:Body>";

        assertThat(parser.parse("soap", message.getBytes(StandardCharsets.UTF_8)))
                .isEqualTo(new ParsedMessage(null, "0202"));
    }

    @Test
    void allowsMissingJsonSequence() {
        String message = "{\"Body\":{\"ReqSvcHeader\":{\"ConsumerId\":\"0202\"}}}";

        assertThat(parser.parse("bzjson", message.getBytes(StandardCharsets.UTF_8)))
                .isEqualTo(new ParsedMessage(null, "0202"));
    }

    @Test
    void stillUsesHeaderSequenceWhenBodySequenceIsMissing() {
        String message = """
                <Envelope><Header><ReqHeader><TranSeqNo>HEADER-SEQ</TranSeqNo></ReqHeader></Header>
                <Body><ReqSvcHeader><ConsumerId>0202</ConsumerId></ReqSvcHeader></Body></Envelope>
                """;

        assertThat(parser.parse("soap", message.getBytes(StandardCharsets.UTF_8)))
                .isEqualTo(new ParsedMessage("HEADER-SEQ", "0202"));
    }

    @Test
    void stillRejectsMissingConsumer() {
        assertThatThrownBy(() -> parser.parse("soap", "<Body></Body>".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(RequestMessageParser.MessageParseException.class)
                .hasMessageContaining("ConsumerId");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "d:", "s:"})
    void parsesSoapWithAdjacentNamespaceAttributes(String prefix) {
        String message = """
                <soap:Envelope xmlns:soap="soap"xmlns:d="metadata"xmlns:s="service">
                <soap:Header><s:ReqHeader><d:TranSeqNo>OUTER</d:TranSeqNo>
                <d:ConsumerId>OUTER</d:ConsumerId></s:ReqHeader></soap:Header>
                <soap:Body><s:Request><s:ReqSvcHeader>
                <%1$sTranSeqNo>11013664246000011</%1$sTranSeqNo>
                <%1$sConsumerId>0202</%1$sConsumerId>
                </s:ReqSvcHeader></s:Request></soap:Body></soap:Envelope>
                """.formatted(prefix);

        ParsedMessage result = parser.parse("soap", message.getBytes(StandardCharsets.UTF_8));

        assertThat(result).isEqualTo(new ParsedMessage("11013664246000011", "0202"));
    }

    @Test
    void fallsBackPerFieldForMalformedSoap() {
        String message = """
                <soap:Envelope xmlns:soap="soap"xmlns:d="metadata"xmlns:s="service">
                <soap:Header><s:ReqHeader><d:ConsumerId>0202</d:ConsumerId>
                </s:ReqHeader></soap:Header><soap:Body><s:ReqSvcHeader>
                <s:TranSeqNo>11013664246000011</s:TranSeqNo>
                <s:ConsumerId> </s:ConsumerId></s:ReqSvcHeader></soap:Body></soap:Envelope>
                """;

        assertThat(parser.parse("soap", message.getBytes(StandardCharsets.UTF_8)))
                .isEqualTo(new ParsedMessage("11013664246000011", "0202"));
    }

    @Test
    void parsesSoapReqSvcHeaderWithNamespace() {
        String message = """
                <soap:Envelope xmlns:soap="http://schemas.xmlsoap.org/soap/envelope/"
                               xmlns:s="http://example/service">
                  <soap:Header><s:ReqHeader><s:ConsumerId>OUTER</s:ConsumerId></s:ReqHeader></soap:Header>
                  <soap:Body><s:Request><s:ReqSvcHeader>
                    <s:TranSeqNo>11013664246000011</s:TranSeqNo>
                    <s:ConsumerId>0202</s:ConsumerId>
                  </s:ReqSvcHeader></s:Request></soap:Body>
                </soap:Envelope>
                """;

        ParsedMessage result = parser.parse("soap", message.getBytes(StandardCharsets.UTF_8));

        assertThat(result.tranSeqNo()).isEqualTo("11013664246000011");
        assertThat(result.consumerSysId()).isEqualTo("0202");
    }

    @Test
    void parsesSoapReqSvcHeaderWithoutNamespace() {
        String message = """
                <Envelope><Header><ReqHeader><ConsumerId>OUTER</ConsumerId></ReqHeader></Header>
                <Body><Request><ReqSvcHeader><TranSeqNo>998090003539</TranSeqNo>
                <ConsumerId>0202</ConsumerId></ReqSvcHeader></Request></Body></Envelope>
                """;

        ParsedMessage result = parser.parse("soap", message.getBytes(StandardCharsets.UTF_8));

        assertThat(result.tranSeqNo()).isEqualTo("998090003539");
        assertThat(result.consumerSysId()).isEqualTo("0202");
    }

    @Test
    void parsesBzJsonBusinessHeader() {
        String message = """
                {"Header":{"ReqHeader":{"ConsumerId":"OUTER"}},
                 "Body":{"ReqSvcHeader":{"TranSeqNo":"11013664246000011","ConsumerId":"08330006"}}}
                """;

        ParsedMessage result = parser.parse("bzjson", message.getBytes(StandardCharsets.UTF_8));

        assertThat(result.tranSeqNo()).isEqualTo("11013664246000011");
        assertThat(result.consumerSysId()).isEqualTo("08330006");
    }

    @Test
    void fallsBackToJsonOuterHeaderWhenBodyFieldIsMissing() {
        String message = """
                {"Header":{"ReqHeader":{"TranSeqNo":"HEADER-SEQ","ConsumerId":"03270004"}},
                 "Body":{"ReqSvcHeader":{"GlobalSeqNo":"OTHER-SEQ"}}}
                """;

        ParsedMessage result = parser.parse("bzjson", message.getBytes(StandardCharsets.UTF_8));

        assertThat(result.tranSeqNo()).isEqualTo("HEADER-SEQ");
        assertThat(result.consumerSysId()).isEqualTo("03270004");
    }

    @Test
    void bodyFieldsTakePrecedenceOverSoapOuterHeader() {
        String message = """
                <Envelope><Header><ReqHeader><TranSeqNo>HEADER-SEQ</TranSeqNo>
                <ConsumerId>OUTER</ConsumerId></ReqHeader></Header>
                <Body><Request><ReqSvcHeader><TranSeqNo>BODY-SEQ</TranSeqNo>
                <ConsumerId>BODY</ConsumerId></ReqSvcHeader></Request></Body></Envelope>
                """;

        ParsedMessage result = parser.parse("soap", message.getBytes(StandardCharsets.UTF_8));

        assertThat(result.tranSeqNo()).isEqualTo("BODY-SEQ");
        assertThat(result.consumerSysId()).isEqualTo("BODY");
    }

    @Test
    void parsesSopTranSeqNoAtByteOffset93AndUsesFirstThreeCharactersAsConsumer() {
        byte[] message = new byte[105];
        byte[] sequence = "998090003539".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(sequence, 0, message, 93, sequence.length);

        ParsedMessage result = parser.parse("sop", message);

        assertThat(result.tranSeqNo()).isEqualTo("998090003539");
        assertThat(result.consumerSysId()).isEqualTo("998");
        assertThat(result.tranDate()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"sop", "sop2cbsp"})
    void readsSopDateFromBytes105Through112(String type) {
        byte[] message = new byte[120];
        byte[] header = "99809000353920261105".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(header, 0, message, 93, header.length);
        message[113] = '9';

        assertThat(parser.parse(type, message))
                .isEqualTo(new ParsedMessage("998090003539", "998", "20261105"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"        ", "\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000"})
    void treatsEmptySopDateAsNull(String date) {
        byte[] message = new byte[113];
        System.arraycopy("998090003539".getBytes(StandardCharsets.US_ASCII), 0, message, 93, 12);
        System.arraycopy(date.getBytes(StandardCharsets.US_ASCII), 0, message, 105, 8);

        assertThat(parser.parse("sop", message).tranDate()).isNull();
    }
}
