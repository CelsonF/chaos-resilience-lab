package com.chaoslab.lab.load;

public enum Outcome {
    /** 2xx com preço ao vivo. */
    OK,
    /** 2xx com preço do cache: o sistema degradou, mas respondeu. */
    DEGRADED,
    /** 5xx. */
    SERVER_ERROR,
    /** 4xx. */
    CLIENT_ERROR,
    /** O cliente desistiu de esperar (timeout da requisição). */
    TIMEOUT,
    /** Conexão recusada ou interrompida. */
    CONNECTION_ERROR;

    public boolean available() {
        return this == OK || this == DEGRADED;
    }
}
