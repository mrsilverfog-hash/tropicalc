package com.tropimon.tropicalc.calc;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Choix de la répartition Smogon adverse d'après ce qu'on a vu : dégâts,
 * vitesse, attaques utilisées. Calcul pur, sans accès au jeu (testé par
 * EstimationSetTest avec les valeurs d'un vrai combat).
 */
public final class EstimationSet {

    private EstimationSet() {
    }

    /** Une attaque physique vue sur une répartition spéciale (ou l'inverse). */
    static final double PENALITE_CATEGORIE = 0.15;

    /**
     * Attaques qui ne disent rien de l'investissement : utilitaires jouées sur
     * tous les sets, ou dégâts qui ne dépendent pas de son Attaque.
     */
    private static final Set<String> ATTAQUES_NEUTRES = Set.of(
        "uturn", "voltswitch", "flipturn", "rapidspin", "mortalspin", "knockoff", "nuzzle", "fakeout",
        "foulplay", "bodypress", "seismictoss", "nightshade", "superfang", "ruination", "naturesmadness",
        "finalgambit", "counter", "mirrorcoat", "metalburst", "comeuppance", "endeavor", "bide", "psywave",
        "sonicboom", "dragonrage", "terablast", "photongeyser", "shellsidearm", "hiddenpower", "struggle",
        "explosion", "selfdestruct", "mistyexplosion", "circlethrow", "dragontail", "clearsmog", "pursuit",
        "icywind", "bulldoze", "rocktomb", "electroweb", "ceaselessedge", "stoneaxe", "fling", "naturalgift");
    private static final Set<String> BOOSTS_PHYSIQUES = Set.of(
        "swordsdance", "dragondance", "bulkup", "honeclaws", "bellydrum", "shiftgear", "coil", "victorydance",
        "tidyup", "howl", "filletaway");
    private static final Set<String> BOOSTS_SPECIAUX = Set.of(
        "nastyplot", "calmmind", "quiverdance", "tailglow", "geomancy", "takeheart");

    /** +1 indice d'un set physique, -1 d'un set spécial, 0 sans indication. */
    public static int indice(String capaciteId, Move.Categorie categorie) {
        if (capaciteId == null || ATTAQUES_NEUTRES.contains(capaciteId)) return 0;
        if (BOOSTS_PHYSIQUES.contains(capaciteId)) return 1;
        if (BOOSTS_SPECIAUX.contains(capaciteId)) return -1;
        if (categorie == Move.Categorie.PHYSIQUE) return 1;
        if (categorie == Move.Categorie.SPECIALE) return -1;
        return 0;
    }

    /** Bilan des attaques vues : +1 que du physique, -1 que du spécial, 0 mixte ou rien. */
    public static int orientation(Collection<Integer> indices) {
        boolean physique = indices.contains(1), special = indices.contains(-1);
        return physique == special ? 0 : physique ? 1 : -1;
    }

    /** Répartition contredite par les attaques vues ? */
    static boolean contreditAttaques(SmogonDataLoader.ParsedSpread s, int orientation) {
        if (orientation == 0) return false;
        Stat baissee = ShowdownIdMapper.nature(s.natureShowdownId()).getStatDiminuee();
        if (orientation > 0) return baissee == Stat.ATTAQUE || (s.spaEv() >= 100 && s.atkEv() < 100);
        return baissee == Stat.ATTAQUE_SPE || (s.atkEv() >= 100 && s.spaEv() < 100);
    }

    /**
     * Son coup m'a fait perdre {@code perte} % alors que {@code stat} en
     * prévoyait min - max : valeurs de sa stat offensive qui l'expliquent.
     */
    public static double[] intervalleOffensif(double stat, double perte, double min, double max) {
        if (min <= 0 || max <= 0 || perte <= 1) return null;
        return new double[]{stat * (perte - 0.5) / max * 0.99, stat * (perte + 0.5) / min * 1.01};
    }

    /** Même chose sur mes coups, pour sa résistance (PV x défense). */
    public static double[] intervalleDefensif(double resistance, double perte, double min, double max) {
        if (min <= 0 || max <= 0 || perte <= 1.5) return null;
        return new double[]{resistance * min / (perte + 1.0) * 0.99, resistance * max / (perte - 1.0) * 1.01};
    }

    /** Partie commune, ou null si les deux mesures se contredisent. */
    public static double[] croiser(double[] a, double[] b) {
        double bas = Math.max(a[0], b[0]), haut = Math.min(a[1], b[1]);
        return bas <= haut ? new double[]{bas, haut} : null;
    }

    public static double borner(double valeur, double[] intervalle) {
        return Math.max(intervalle[0], Math.min(intervalle[1], valeur));
    }

    /** Stat (Atq, AtqSpé) ou résistance PV x défense (Déf, DéfSpé). */
    public static double valeur(Pokemon p, Stat stat) {
        double v = p.getStatCalculee(stat);
        return stat == Stat.DEFENSE || stat == Stat.DEFENSE_SPE ? v * p.getPvMax() : v;
    }

    /**
     * L'intervalle est-il atteignable par un set de cette espèce (0 à 252 EV,
     * nature - à +) ? Sinon c'est un objet ou un talent, pas des EV.
     */
    public static boolean atteignable(Pokemon p, Stat stat, double[] intervalle) {
        Nature moins, plus;
        switch (stat) {
            case ATTAQUE -> { moins = Nature.MODESTE; plus = Nature.RIGIDE; }
            case ATTAQUE_SPE -> { moins = Nature.RIGIDE; plus = Nature.MODESTE; }
            case DEFENSE -> { moins = Nature.PRESSE; plus = Nature.ASSURE; }
            case DEFENSE_SPE -> { moins = Nature.NAIF; plus = Nature.CALME; }
            default -> { return false; }
        }
        double bas = valeur(p.copieAvecEvNature(Map.of(stat, 0, Stat.PV, 0), moins), stat);
        double haut = valeur(p.copieAvecEvNature(Map.of(stat, 252, Stat.PV, 252), plus), stat);
        return intervalle[1] >= bas && intervalle[0] <= haut;
    }

    /** Ce qu'on sait de lui, pour départager les répartitions. */
    public record Constats(int vitMin, int vitMax, boolean mouchoir, boolean talentVitesse, int orientation,
                           Map<Stat, double[]> intervalles, Map<Stat, Double> facteurs) {
        public boolean vide() {
            return vitMin <= 0 && vitMax == Integer.MAX_VALUE && orientation == 0
                && intervalles.isEmpty() && facteurs.isEmpty();
        }
    }

    /**
     * Écart entre une répartition et les constats : 0 = tout colle.
     * Intervalles et facteurs sont exprimés par rapport au set n°1 (pTop).
     */
    static double ecart(SmogonDataLoader.ParsedSpread s, Pokemon p, Pokemon pTop, Constats c) {
        double total = 0;
        int vit = (int) (p.getStatCalculee(Stat.VITESSE) * (c.mouchoir() ? 1.5 : 1.0));
        if (c.vitMin() > 0 && !c.talentVitesse() && vit < c.vitMin()) total += 0.10 + (double) (c.vitMin() - vit) / c.vitMin();
        if (c.vitMax() < Integer.MAX_VALUE && vit > c.vitMax()) total += 0.10 + (double) (vit - c.vitMax()) / vit;
        for (Stat st : new Stat[]{Stat.ATTAQUE, Stat.ATTAQUE_SPE, Stat.DEFENSE, Stat.DEFENSE_SPE}) {
            double ratio = valeur(p, st) / valeur(pTop, st);
            double[] i = c.intervalles().get(st);
            if (i != null) {
                if (ratio < i[0]) total += 0.02 + (i[0] - ratio) / i[0];
                else if (ratio > i[1]) total += 0.02 + (ratio - i[1]) / i[1];
                continue;
            }
            Double f = c.facteurs().get(st);
            if (f == null) continue;
            // « au plus » (f < 1) : la vraie valeur est entre -15 % (jet) et la borne ; « au moins » : l'inverse
            double r = ratio / f;
            double bas = f < 1 ? 0.83 : 0.95, haut = f < 1 ? 1.05 : 1.20;
            if (r < bas) total += 0.02 + bas - r;
            else if (r > haut) total += 0.02 + r - haut;
        }
        if (contreditAttaques(s, c.orientation())) total += PENALITE_CATEGORIE;
        return total;
    }

    /** {@code p} avec la nature et les EV de cette répartition, sans correction. */
    public static Pokemon squelette(Pokemon base, SmogonDataLoader.ParsedSpread s) {
        Pokemon.Builder b = Pokemon.builder(base.getEspece(), base.getNiveau(), base.getType1(), base.getType2());
        for (Stat st : Stat.values()) b.statBase(st, base.getStatBase(st));
        b.ev(Stat.PV, s.hpEv());
        b.ev(Stat.ATTAQUE, s.atkEv());
        b.ev(Stat.DEFENSE, s.defEv());
        b.ev(Stat.ATTAQUE_SPE, s.spaEv());
        b.ev(Stat.DEFENSE_SPE, s.spdEv());
        b.ev(Stat.VITESSE, s.speEv());
        b.nature(ShowdownIdMapper.nature(s.natureShowdownId()));
        return b.build();
    }

    /**
     * La répartition la plus jouée qui colle à tout ce qu'on a vu ; si aucune
     * ne colle parfaitement, celle qui s'en écarte le moins.
     */
    public static SmogonDataLoader.ParsedSpread choisir(Pokemon base, List<SmogonDataLoader.ParsedSpread> l, Constats c) {
        SmogonDataLoader.ParsedSpread choisi = l.get(0);
        if (c.vide()) return choisi;
        Pokemon pTop = squelette(base, choisi);
        double meilleur = Double.MAX_VALUE;
        for (SmogonDataLoader.ParsedSpread s : l) {
            double e = ecart(s, squelette(base, s), pTop, c);
            // une répartition moins jouée doit faire nettement mieux
            if (e < meilleur - 0.01 || (e == 0 && meilleur > 0)) {
                meilleur = e;
                choisi = s;
            }
            if (e == 0) break;
        }
        return choisi;
    }

    /**
     * Vitesse observée à un niveau, traduite à un autre (arènes bloquées au
     * niveau 50 ou 100) : on essaie tous les IV, EV, natures, avec et sans
     * Mouchoir, et on garde la borne la plus prudente. null si rien ne colle.
     */
    public static Integer convertirVitesse(int vitesseBase, int borne, int niveauVu, int niveau, boolean plancher) {
        if (niveauVu == niveau) return borne;
        Integer r = null;
        for (int ivEv = 0; ivEv <= 94; ivEv++) {
            for (double nature : new double[]{0.9, 1.0, 1.1}) {
                for (double objet : new double[]{1.0, 1.5}) {
                    int vu = vitesse(vitesseBase, ivEv, niveauVu, nature, objet);
                    if (plancher ? vu < borne : vu > borne) continue;
                    int v = vitesse(vitesseBase, ivEv, niveau, nature, objet);
                    if (r == null || (plancher ? v < r : v > r)) r = v;
                }
            }
        }
        return r;
    }

    private static int vitesse(int base, int ivEv, int niveau, double nature, double objet) {
        return (int) ((int) (((2 * base + ivEv) * niveau / 100 + 5) * nature) * objet);
    }
}
