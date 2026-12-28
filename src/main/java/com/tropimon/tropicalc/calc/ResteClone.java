package com.tropimon.tropicalc.calc;

/**
 * Ce qu'il reste d'un Clone, en part de ses PV de départ (1/4 des PV max du
 * porteur). Le jeu annonce que le Clone a encaissé, pas de combien : on retire
 * les dégâts calculés, d'où une fourchette bas - haut.
 */
public final class ResteClone {

    private double bas = 1, haut = 1;

    public void neuf() {
        bas = 1;
        haut = 1;
    }

    public boolean estNeuf() {
        return haut >= 1 && bas >= 1;
    }

    public double getBas() {
        return bas;
    }

    public double getHaut() {
        return haut;
    }

    /** Le Clone vient d'encaisser min à max (part de ses PV) et tient encore. */
    public void entamer(double min, double max) {
        bas = Math.max(0.01, bas - max);
        haut = Math.max(bas + 0.01, haut - min);
    }

    /** Chance que ces dégâts (un par jet) cassent le Clone ; pvClone = PV d'un Clone neuf. */
    public double chanceDeCasser(int[] degatsParRoll, int pvClone) {
        if (degatsParRoll.length == 0) return 0;
        double total = 0;
        for (int d : degatsParRoll) {
            double part = (double) d / pvClone;
            total += part >= haut ? 1 : part < bas ? 0 : (part - bas) / (haut - bas);
        }
        return total / degatsParRoll.length;
    }
}
