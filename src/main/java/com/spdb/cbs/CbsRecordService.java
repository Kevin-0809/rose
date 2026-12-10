package com.spdb.cbs;

import com.spdb.message.utils.SopSerialUtils;
import com.spdb.web.PageRequestParams;
import com.spdb.web.PagedResult;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.io.InputStream;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

@Service
public class CbsRecordService {
    private static final String SUCCESS_RESPONSE_CODE = "AAAAAAA";
    private static final String MESSAGE_TYPE = "sop";

    private static final String LIST_COLUMNS = """
            jioyno,
            jioyrq,
            jioysj,
            trim(jiaoym) as jiaoym,
            trim(jio1gy) as jio1gy,
            trim(guiyls) as guiyls,
            trim(jioyls) as jioyls,
            trim(yycwdm) as yycwdm,
            trim(chlibz) as chlibz,
            trim(jiluzt) as jiluzt,
            jyzosj,
            maczsj
            """;

    private static final String DETAIL_COLUMNS = """
            jioyno,
            jioyrq,
            jioysj,
            trim(jiaoym) as jiaoym,
            trim(jio1gy) as jio1gy,
            trim(guiyls) as guiyls,
            trim(jioyls) as jioyls,
            trim(chlibz) as chlibz,
            yuansj,
            jyzosj,
            maczsj,
            trim(yngyjg) as yngyjg,
            trim(zhngdh) as zhngdh,
            trim(yycwdm) as yycwdm,
            trim(jiluzt) as jiluzt
            """;

    private final NamedParameterJdbcTemplate cbsdsJdbc;
    private final NamedParameterJdbcTemplate jdbc;
    private final String sourceTable;
    private final PageQuery pageQuery;

    @Autowired
    public CbsRecordService(@Qualifier("cbsdsJdbcTemplate") NamedParameterJdbcTemplate cbsdsJdbc,
                            NamedParameterJdbcTemplate jdbc,
                            @Value("${rose.collect.528.table:cbs.bjybw}") String sourceTable) {
        this(cbsdsJdbc, jdbc, sourceTable, PageQuery.informix());
    }

    CbsRecordService(NamedParameterJdbcTemplate cbsdsJdbc,
                     NamedParameterJdbcTemplate jdbc,
                     String sourceTable,
                     PageQuery pageQuery) {
        this.cbsdsJdbc = cbsdsJdbc;
        this.jdbc = jdbc;
        this.sourceTable = sourceTable;
        this.pageQuery = pageQuery;
    }

    public PagedResult<CbsRecordRow> search(CbsRecordSearch search, PageRequestParams pageParams) {
        MapSqlParameterSource params = new MapSqlParameterSource();
        String where = whereClause(search, params);
        Long totalValue = cbsdsJdbc.queryForObject(
                "select count(*) from " + sourceTable + where, params, Long.class);
        long total = totalValue == null ? 0L : totalValue;
        int totalPages = pageParams.totalPages(total);
        int displayPage = Math.min(pageParams.page(), totalPages);
        int offset = (displayPage - 1) * pageParams.size();
        List<CbsRecordRow> rows = total == 0
                ? List.of()
                : cbsdsJdbc.query(pageQuery.sql(LIST_COLUMNS,
                        " from " + sourceTable + where + " order by jioyno desc",
                        offset, pageParams.size()), params, this::mapRow);
        return new PagedResult<>(rows, total, displayPage, pageParams.size(),
                totalPages, pageParams.allowedSizes());
    }

    public Optional<CbsRecordDetail> detail(long jioyno) {
        return cbsdsJdbc.query("select " + DETAIL_COLUMNS + " from " + sourceTable
                                + " where jioyno = :jioyno",
                        new MapSqlParameterSource("jioyno", jioyno),
                        (rs, rowNum) -> mapDetail(rs))
                .stream()
                .findFirst();
    }

    public Optional<byte[]> message(long jioyno) {
        List<byte[]> rows = cbsdsJdbc.query("select yuansj from " + sourceTable
                                + " where jioyno = :jioyno",
                        new MapSqlParameterSource("jioyno", jioyno),
                        (rs, rowNum) -> readMessage(rs));
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        byte[] message = rows.get(0);
        return Optional.of(message == null ? new byte[0] : message);
    }

    private String whereClause(CbsRecordSearch search, MapSqlParameterSource params) {
        StringBuilder where = new StringBuilder(" where 1 = 1");
        if (search.cleanJioyno() != null) {
            where.append(" and jioyno = :jioyno");
            params.addValue("jioyno", Long.parseLong(search.cleanJioyno()));
        }
        if (search.cleanDateFrom() != null) {
            where.append(" and jioyrq >= :dateFrom");
            params.addValue("dateFrom", search.cleanDateFrom());
        }
        if (search.cleanDateTo() != null) {
            where.append(" and jioyrq <= :dateTo");
            params.addValue("dateTo", search.cleanDateTo());
        }
        List<String> tranCodes = search.tranCodeList();
        if (!tranCodes.isEmpty()) {
            where.append(" and upper(trim(jiaoym)) in (:tranCodes)");
            params.addValue("tranCodes", tranCodes);
        }
        String category = search.cleanResponseCategory();
        if (CbsRecordSearch.RESPONSE_SUCCESS.equals(category)) {
            where.append(" and trim(yycwdm) = '").append(SUCCESS_RESPONSE_CODE).append("'");
        } else if (CbsRecordSearch.RESPONSE_FAILED.equals(category)) {
            where.append(" and (yycwdm is null or trim(yycwdm) <> '")
                    .append(SUCCESS_RESPONSE_CODE).append("')");
        }
        if (search.cleanTellerNo() != null) {
            where.append(" and trim(jio1gy) = :tellerNo");
            params.addValue("tellerNo", search.cleanTellerNo());
        }
        if (search.cleanGuiyls() != null) {
            where.append(" and trim(guiyls) = :guiyls");
            params.addValue("guiyls", search.cleanGuiyls());
        }
        if (search.cleanJioyls() != null) {
            where.append(" and trim(jioyls) = :jioyls");
            params.addValue("jioyls", search.cleanJioyls());
        }
        return where.toString();
    }

    private CbsRecordRow mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new CbsRecordRow(
                rs.getLong("jioyno"),
                rs.getString("jioyrq"),
                nullableInteger(rs, "jioysj"),
                rs.getString("jiaoym"),
                rs.getString("jio1gy"),
                rs.getString("guiyls"),
                rs.getString("jioyls"),
                rs.getString("yycwdm"),
                rs.getString("chlibz"),
                rs.getString("jiluzt"),
                rs.getBigDecimal("jyzosj"),
                rs.getBigDecimal("maczsj")
        );
    }

    private CbsRecordDetail mapDetail(ResultSet rs) throws SQLException {
        String jiaoym = rs.getString("jiaoym");
        byte[] message = readMessage(rs);
        String globalSeqNo = null;
        String globalSeqError = null;
        try {
            globalSeqNo = SopSerialUtils.extractGlobalSerialNo(message);
        } catch (RuntimeException ex) {
            globalSeqError = ex.getMessage();
        }
        return new CbsRecordDetail(
                rs.getLong("jioyno"),
                rs.getString("jioyrq"),
                nullableInteger(rs, "jioysj"),
                jiaoym,
                rs.getString("jio1gy"),
                rs.getString("guiyls"),
                rs.getString("jioyls"),
                rs.getString("chlibz"),
                rs.getBigDecimal("jyzosj"),
                rs.getBigDecimal("maczsj"),
                rs.getString("yngyjg"),
                rs.getString("zhngdh"),
                rs.getString("yycwdm"),
                rs.getString("jiluzt"),
                txnCodePreview(jiaoym),
                message == null ? 0 : message.length,
                globalSeqNo,
                globalSeqError,
                CbsHexFormatter.format(message)
        );
    }

    private String txnCodePreview(String tranCode) {
        String code = tranCode == null ? "" : tranCode.trim().toUpperCase(Locale.ROOT);
        List<String> esfServiceCodes = jdbc.queryForList("""
                        select trim(esf_service_code)
                        from tp_online_service_in
                        where upper(trim(tran_code)) = :tranCode
                        order by trim(esf_service_code)
                        """,
                new MapSqlParameterSource("tranCode", code), String.class);
        String serviceCode = esfServiceCodes.stream()
                .filter(StringUtils::hasText)
                .map(value -> value.replace(".", ""))
                .findFirst()
                .orElse(code);
        return serviceCode + "&" + MESSAGE_TYPE;
    }

    private Integer nullableInteger(ResultSet rs, String column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }

    private static byte[] readMessage(ResultSet rs) throws SQLException {
        byte[] message = rs.getBytes("yuansj");
        if (message != null) {
            return message;
        }
        try (InputStream in = rs.getBinaryStream("yuansj")) {
            return in == null ? null : in.readAllBytes();
        } catch (IOException ex) {
            throw new SQLException("读取 yuansj 报文字节失败", ex);
        }
    }

    interface PageQuery {
        String sql(String columns, String fromWhereOrderBy, int offset, int size);

        static PageQuery informix() {
            return (columns, fromWhereOrderBy, offset, size) ->
                    "select skip " + offset + " first " + size + " " + columns + fromWhereOrderBy;
        }

        static PageQuery standard() {
            return (columns, fromWhereOrderBy, offset, size) ->
                    "select " + columns + fromWhereOrderBy + " limit " + size + " offset " + offset;
        }
    }
}
