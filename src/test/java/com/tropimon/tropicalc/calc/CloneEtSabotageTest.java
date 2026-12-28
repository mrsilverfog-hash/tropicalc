package com.tropimon.tropicalc.calc;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Erreurs relevées dans les logs du 27 et du 28/12. */
class CloneEtSabotageTest {

    private static Pokemon pokemon(String nom, PokemonType t1, PokemonType t2) {
        Pokemon.Builder b = Pokemon.builder(nom, 50, t1, t2);
        for (Stat s : Stat.values()) b.statBase(s, 90);
        return b.build();
    }

    private static DamageCalculator.Resultat coup(String id, Pokemon a, Pokemon d) {
        Move c = Move.builder(id, PokemonType.COMBAT, Move.Categorie.PHYSIQUE).puissance(90).build();
        return DamageCalculator.calculer(a, d, c, new Field(), new Field.Ecrans(), false);
    }

    @Test
    void cloneNeufPuisEntame() {
        ResteClone c = new ResteClone();
        int[] coups = {30, 32, 34, 36};   // 75 à 90 % d'un Clone de 40 PV
        assertTrue(c.estNeuf());
        assertTrue(c.chanceDeCasser(coups, 40) == 0);
        c.entamer(0.75, 0.90);
        assertTrue(!c.estNeuf());
        assertTrue(c.chanceDeCasser(coups, 40) == 1);
        c.neuf();
        assertTrue(c.chanceDeCasser(coups, 40) == 0);
        assertTrue(c.chanceDeCasser(new int[]{38, 40}, 40) == 0.5);
    }

    @Test
    void cloneEncaissePlusQuePrevu() {
        ResteClone c = new ResteClone();
        for (int i = 0; i < 5; i++) c.entamer(0.4, 0.5);
        assertTrue(c.getBas() > 0 && c.getHaut() > c.getBas() && c.getHaut() < 0.1);
    }

    /** Exagide sur Grotadmorv à +4 : 32 % pour 11 - 13 % prévus. */
    @Test
    void lameSainteIgnoreLesBoostsDeDefense() {
        Pokemon a = pokemon("aegislash", PokemonType.ACIER, PokemonType.SPECTRE);
        Pokemon d = pokemon("muk", PokemonType.POISON, null);
        int sansBoost = coup("sacredsword", a, d).degatsMax;
        int autre = coup("brickbreak", a, d).degatsMax;
        d.setStage(Stat.DEFENSE, 4);
        assertEquals(sansBoost, coup("sacredsword", a, d).degatsMax);
        assertTrue(coup("brickbreak", a, d).degatsMax < autre / 2);
    }

    @Test
    void sabotageSansBonusSurUnCristalZ() {
        Pokemon a = pokemon("muk", PokemonType.POISON, null);
        Pokemon d = pokemon("scizor", PokemonType.INSECTE, null);
        int sansObjet = coup("knockoff", a, d).degatsMax;
        d.setObjet("Cristal Z");
        assertEquals(sansObjet, coup("knockoff", a, d).degatsMax);
        d.setObjet("Restes");
        assertTrue(coup("knockoff", a, d).degatsMax > sansObjet * 1.4);
    }
}
