package gg.aurora;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Identité du mod, sans aucune dépendance : n'importe quelle classe peut l'utiliser sans dépendre d'AuroraClient. */
public final class Aurora {
    public static final String MOD_ID = "aurora";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private Aurora() {}
}
