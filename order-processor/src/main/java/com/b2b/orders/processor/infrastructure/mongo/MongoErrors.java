package com.b2b.orders.processor.infrastructure.mongo;

import com.mongodb.MongoException;

final class MongoErrors {

    private static final int WRITE_CONFLICT = 112;

    private MongoErrors() {
    }

    /**
     * Dos transacciones que escriben la misma clave no esperan: la segunda recibe WriteConflict
     * (TransientTransactionError). Se reintenta la transacción completa; ya comprometida la primera, el reintento
     * ve el E11000 y se clasifica como duplicado, conflicto u obsoleto.
     */
    static boolean isTransientTransactionFailure(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof MongoException m && (m.hasErrorLabel(MongoException.TRANSIENT_TRANSACTION_ERROR_LABEL)
                    || m.hasErrorLabel(MongoException.UNKNOWN_TRANSACTION_COMMIT_RESULT_LABEL)
                    || m.getCode() == WRITE_CONFLICT)) {
                return true;
            }
        }
        return false;
    }
}
