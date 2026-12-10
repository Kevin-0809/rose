package com.spdb.collect;

import java.util.List;

public record CbsCollectResult(
        int scannedRows,
        int insertedRows,
        int skippedRows,
        List<String> fallbackTranCodes,
        List<String> errors
) {
    public boolean hasErrors() {
        return errors != null && !errors.isEmpty();
    }
}
