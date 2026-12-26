package com.tropimon.tropicalc.calc;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Valeurs du combat du 21/12 contre Kkohai_ (arène bloquée au niveau 50). */
class EstimationSetTest {

    private static final SmogonDataLoader.ParsedSpread RAPIDE =
        new SmogonDataLoader.ParsedSpread("jolly", 0, 252, 0, 0, 4, 252, 10);
    private static final SmogonDataLoader.ParsedSpread RIGIDE =
        new SmogonDataLoader.ParsedSpread("adamant", 0, 252, 0, 0, 4, 252, 5);
    private static final SmogonDataLoader.ParsedSpread SPECIAL =
        new SmogonDataLoader.ParsedSpread("timid", 0, 0, 0, 252, 4, 252, 2);
    private static final List<SmogonDataLoader.ParsedSpread> SPREADS = List.of(RAPIDE, SPECIAL, RIGIDE);

    private static Pokemon malvalame(int niveau) {
        return Pokemon.builder("ceruledge", niveau, PokemonType.values()[0], null)
            .statBase(Stat.PV, 75).statBase(Stat.ATTAQUE, 125).statBase(Stat.DEFENSE, 80)
            .statBase(Stat.ATTAQUE_SPE, 60).statBase(Stat.DEFENSE_SPE, 100).statBase(Stat.VITESSE, 85).build();
    }

    private static EstimationSet.Constats constats(int min, int max, int orientation, Map<Stat, double[]> intervalles) {
        return new EstimationSet.Constats(min, max, false, false, orientation, intervalles, Map.of());
    }

    @Test
    void degatsDeMalvalameDesignentRigide() {
        double[] i = EstimationSet.intervalleOffensif(177, 47.3, 41.0, 48.6);
        i = EstimationSet.croiser(i, EstimationSet.intervalleOffensif(177, 50.9, 41.0, 48.6));
        i = EstimationSet.croiser(i, EstimationSet.intervalleOffensif(177, 71.2, 57.5, 68.6));
        assertNotNull(i);
        assertTrue(i[0] > 177 && i[0] <= 194 && i[1] >= 194, i[0] + " - " + i[1]);
        Pokemon top = EstimationSet.squelette(malvalame(50), RAPIDE);
        assertEquals(177, top.getStatCalculee(Stat.ATTAQUE));
        assertTrue(EstimationSet.atteignable(top, Stat.ATTAQUE, i));
        Map<Stat, double[]> m = Map.of(Stat.ATTAQUE, new double[]{i[0] / 177, i[1] / 177});
        for (int niveau : new int[]{50, 100}) {
            assertSame(RIGIDE, EstimationSet.choisir(malvalame(niveau), SPREADS, constats(0, Integer.MAX_VALUE, 1, m)));
        }
    }

    /** 26/12 : Rapace à 33,7 et 34,9 % pour 22,7 - 26,7 % prévus avec 107 d'Attaque. */
    @Test
    void corvaillusOffensif() {
        SmogonDataLoader.ParsedSpread defensif = new SmogonDataLoader.ParsedSpread("impish", 252, 0, 168, 0, 88, 0, 10);
        SmogonDataLoader.ParsedSpread offensif = new SmogonDataLoader.ParsedSpread("adamant", 252, 252, 0, 0, 4, 0, 1);
        Pokemon base = Pokemon.builder("corviknight", 50, PokemonType.values()[0], null)
            .statBase(Stat.PV, 98).statBase(Stat.ATTAQUE, 87).statBase(Stat.DEFENSE, 105)
            .statBase(Stat.ATTAQUE_SPE, 53).statBase(Stat.DEFENSE_SPE, 85).statBase(Stat.VITESSE, 67).build();
        Pokemon top = EstimationSet.squelette(base, defensif);
        assertEquals(107, top.getStatCalculee(Stat.ATTAQUE));
        double[] i = EstimationSet.croiser(EstimationSet.intervalleOffensif(107, 33.7, 22.7, 26.7),
            EstimationSet.intervalleOffensif(107, 34.9, 22.7, 26.7));
        assertNotNull(i);
        assertTrue(EstimationSet.atteignable(top, Stat.ATTAQUE, i));
        assertSame(offensif, EstimationSet.choisir(base, List.of(defensif, offensif), constats(0, Integer.MAX_VALUE, 1,
            Map.of(Stat.ATTAQUE, new double[]{i[0] / 107, i[1] / 107}))));
    }

    @Test
    void sansRienVuOnGardeLeSetLePlusJoue() {
        assertSame(RAPIDE, EstimationSet.choisir(malvalame(50), SPREADS, constats(0, Integer.MAX_VALUE, 0, Map.of())));
    }

    @Test
    void attaquesSpecialesVues() {
        assertSame(SPECIAL, EstimationSet.choisir(malvalame(50), SPREADS, constats(0, Integer.MAX_VALUE, -1, Map.of())));
        assertSame(RAPIDE, EstimationSet.choisir(malvalame(50), SPREADS, constats(0, Integer.MAX_VALUE, 1, Map.of())));
        assertEquals(0, EstimationSet.orientation(List.of(1, -1, 0)));
        assertEquals(0, EstimationSet.indice("uturn", Move.Categorie.PHYSIQUE));
        assertEquals(-1, EstimationSet.indice("nastyplot", null));
    }

    @Test
    void plusLentQueMoi() {
        // 150 en Jovial, 137 en Rigide : vu plus lent que 140
        assertSame(RIGIDE, EstimationSet.choisir(malvalame(50), SPREADS, constats(0, 140, 1, Map.of())));
    }

    @Test
    void ecartImpossibleParLesEv() {
        Pokemon top = EstimationSet.squelette(malvalame(50), RAPIDE);
        assertFalse(EstimationSet.atteignable(top, Stat.ATTAQUE, new double[]{260, 300}));
    }

    @Test
    void minotaupe204AuNiveau100() {
        int v = EstimationSet.convertirVitesse(88, 204, 100, 50, true);
        assertTrue(v >= 95 && v <= 105, "" + v);
        assertEquals(204, EstimationSet.convertirVitesse(88, 204, 100, 100, true));
    }

    @Test
    void conversionJamaisContredite() {
        // La vraie vitesse respecte toujours la borne traduite, dans les deux sens
        for (int base = 20; base <= 150; base += 13) {
            for (int[] n : new int[][]{{100, 50}, {50, 100}}) {
                for (int iv = 0; iv <= 94; iv += 7) {
                    int vu = (2 * base + iv) * n[0] / 100 + 5, vrai = (2 * base + iv) * n[1] / 100 + 5;
                    assertTrue(EstimationSet.convertirVitesse(base, vu, n[0], n[1], true) <= vrai);
                    assertTrue(EstimationSet.convertirVitesse(base, vu, n[0], n[1], false) >= vrai);
                }
            }
        }
    }
}
