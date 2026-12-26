package com.tropimon.tropicalc.calc;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Brutapode du 26/12 au niveau 50 : 164 à l'entrée, 246 après un Turbo (log). */
class TurboTest {

    private static Pokemon brutapode(String talent) {
        return Pokemon.builder("scolipede", 50, PokemonType.values()[0], null)
            .statBase(Stat.VITESSE, 112).ev(Stat.VITESSE, 252).nature(Nature.HARDI).talent(talent).build();
    }

    private static int apres(Pokemon p, boolean ventArriere) {
        return DamageCalculator.vitesseApresTurbo(p, Field.Meteo.AUCUNE, Field.TypeTerrain.AUCUN, ventArriere);
    }

    @Test
    void unCranDePlus() {
        Pokemon p = brutapode("Turbo");
        assertEquals(164, p.getStatCalculee(Stat.VITESSE));
        assertEquals(246, apres(p, false));
        assertEquals(492, apres(p, true));
        assertEquals(0, p.getStage(Stat.VITESSE));
        p.setStage(Stat.VITESSE, 1);
        assertEquals(328, apres(p, false));
    }

    @Test
    void rienSansTurboOuAuMaximum() {
        assertEquals(-1, apres(brutapode("Essaim"), false));
        Pokemon p = brutapode("Turbo");
        p.setStage(Stat.VITESSE, 6);
        assertEquals(-1, apres(p, false));
    }
}
