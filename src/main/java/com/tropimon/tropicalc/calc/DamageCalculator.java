package com.tropimon.tropicalc.calc;

import java.util.Map;

public class DamageCalculator {

    public static class Resultat {
        public final int[] degatsParRoll;
        public final int degatsMin;
        public final int degatsMax;
        public final double pourcentageMin;
        public final double pourcentageMax;
        public final boolean immunise;
        public final boolean koGaranti;
        public final boolean koPossible;
        public final double efficaciteType;

        private Resultat(int[] degatsParRoll, double pvMaxDefenseur, int pvActuelsDefenseur,
                          boolean immunise, double efficaciteType, String defenseurRobuste,
                          String defenseurObjet, boolean capacitePhysique) {
            this.degatsParRoll = degatsParRoll;
            this.immunise = immunise;
            this.efficaciteType = efficaciteType;

            if (degatsParRoll.length == 0) {
                this.degatsMin = 0;
                this.degatsMax = 0;
                this.pourcentageMin = 0;
                this.pourcentageMax = 0;
                this.koGaranti = false;
                this.koPossible = false;
                return;
            }

            int degatsBrutMin = degatsParRoll[0];
            int degatsBrutMax = degatsParRoll[degatsParRoll.length - 1];

            // Tête de Gel (Bekaglaçon) : bloque TOTALEMENT (0 dégât, pas de
            // coût fixe) le premier coup de catégorie PHYSIQUE si intact.
            // Ne protège PAS contre le spécial, même Choc Psy/Lame Ointe qui
            // utilisent la Défense physique mais restent catégorie spéciale.
            boolean teteDeGelActive = "Tête de Gel".equals(defenseurRobuste)
                && pvActuelsDefenseur == (int) pvMaxDefenseur
                && capacitePhysique;
            if (teteDeGelActive) {
                degatsBrutMin = 0;
                degatsBrutMax = 0;
            }

            // Fantômasque (Mimiquant/Mimigal) : le déguisement intact absorbe
            // le coup, remplacé par exactement 1/8 des PV max de "costume
            // brisé" (pas les dégâts réels de la capacité). Approximation :
            // "déguisement intact" = à pleins PV (pas de suivi d'état dédié).
            boolean deguisementIntact = "Fantômasque".equals(defenseurRobuste)
                && pvActuelsDefenseur == (int) pvMaxDefenseur;
            if (deguisementIntact) {
                int cout = Math.max(1, (int) (pvMaxDefenseur / 8));
                degatsBrutMin = cout;
                degatsBrutMax = cout;
            }
            this.degatsMin = degatsBrutMin;
            this.degatsMax = degatsBrutMax;
            this.pourcentageMin = pvMaxDefenseur == 0 ? 0 : (100.0 * this.degatsMin) / pvMaxDefenseur;
            this.pourcentageMax = pvMaxDefenseur == 0 ? 0 : (100.0 * this.degatsMax) / pvMaxDefenseur;

            // Fermeté ou Ceinture Focus : survit à 1 PV sur un coup fatal
            // si à pleins PV (garanti, pas de chance d'échec pour ces deux-là)
            boolean protectionActive = ("Fermeté".equals(defenseurRobuste)
                || "Ceinture Focus".equals(defenseurObjet))
                && pvActuelsDefenseur == (int) pvMaxDefenseur;
            if (protectionActive) {
                this.koGaranti = false;
                this.koPossible = degatsMax >= pvActuelsDefenseur && degatsMin < pvActuelsDefenseur;
            } else {
                this.koGaranti = degatsMin >= pvActuelsDefenseur;
                this.koPossible = degatsMax >= pvActuelsDefenseur;
            }
        }

        public static Resultat immunise() { return new Resultat(new int[0], 0, 0, true, 0.0, null, null, false); }
        public static Resultat sansDegats() { return new Resultat(new int[0], 0, 0, false, 1.0, null, null, false); }

        private static Resultat depuis(int[] degats, Pokemon defenseur, double efficacite, Move capacite) {
            return new Resultat(degats, defenseur.getPvMax(), defenseur.getPvActuels(), false, efficacite,
                defenseur.getTalent(), defenseur.getObjet(),
                capacite.getCategorie() == Move.Categorie.PHYSIQUE);
        }
    }

    private DamageCalculator() {}

    // Seules espèces du jeu où Protéen (Kecleon exclu, jamais joué en
    // compétitif) ou Libéro sont un talent caché quasi-systématiquement
    // utilisé plutôt qu'une simple option parmi d'autres.
    private static final java.util.Set<String> ESPECES_PROTEEN_LIBERO_QUASI_CERTAIN =
        java.util.Set.of("meowscarada", "cinderace", "greninja");

    /**
     * Capacités qui font toujours un coup critique (Tour de Magie, Poing
     * Obscur, Torrent de Coups, Yama Arashi, Souffle Glacé).
     */
    private static final java.util.Set<String> CAPACITES_TOUJOURS_CRITIQUES = java.util.Set.of(
        "flowertrick", "wickedblow", "surgingstrikes", "stormthrow", "frostbreath");

    /**
     * Calcul de dégâts, étape par étape comme le jeu (formule de Showdown,
     * vérifiée par les tests contre le calculateur officiel) :
     * puissance -> attaque -> défense -> dégâts de base -> météo -> critique
     * -> 16 jets -> STAB -> efficacité -> brûlure -> modificateurs finaux.
     * Chaque étape a son propre arrondi ; voir ModifierContext.
     */
    public static Resultat calculer(Pokemon attaquant, Pokemon defenseur, Move capacite,
                                     Field terrain, Field.Ecrans ecransDefenseur, boolean critique) {
        int[] coups = coupsEffectifs(capacite, attaquant);
        Resultat premier = calculerCoup(attaquant, defenseur, capacite, terrain, ecransDefenseur, critique, 1);
        if (coups[1] <= 1 || premier.immunise || premier.degatsParRoll.length == 0) return premier;

        int[][] matrice = matriceCoups(attaquant, defenseur, capacite, terrain, ecransDefenseur, critique, coups[1]);
        // Fantômasque / Tête de Gel intacts : seul le premier coup est absorbé
        if (defenseur.getPvActuels() == defenseur.getPvMax()) {
            if ("Fantômasque".equals(defenseur.getTalent())) {
                java.util.Arrays.fill(matrice[0], Math.max(1, defenseur.getPvMax() / 8));
            } else if ("Tête de Gel".equals(defenseur.getTalent())
                    && capacite.getCategorie() == Move.Categorie.PHYSIQUE) {
                java.util.Arrays.fill(matrice[0], 0);
            }
        }
        int[] repartition = repartitionTotale(matrice, poidsNombreDeCoups(coups));
        // Fermeté / Ceinture Focus ne protègent que d'un coup unique : pas de
        // défenseurRobuste ni d'objet ici, le total se lit tel quel.
        return new Resultat(repartition, defenseur.getPvMax(), defenseur.getPvActuels(), false,
            premier.efficaciteType, null, null, capacite.getCategorie() == Move.Categorie.PHYSIQUE);
    }

    /**
     * Dégâts de chaque coup d'une capacité multi-coups ([coup][jet]), comme
     * la matrice de Showdown : Multiécaille ne compte qu'au premier coup,
     * Endurance / Armurouillée / Sable Humide changent la Défense entre deux
     * coups, Triple Axel et Triple Pied montent en puissance (20/40/60).
     * Null si la capacité n'inflige pas de dégâts.
     */
    public static int[][] matriceCoups(Pokemon attaquant, Pokemon defenseur, Move capacite, Field terrain,
                                       Field.Ecrans ecransDefenseur, boolean critique, int nombreDeCoups) {
        int[][] matrice = new int[nombreDeCoups][];
        int defenseOrigine = defenseur.getStage(Stat.DEFENSE);
        boolean lucidite = "Lucidité".equals(attaquant.getTalent());
        String talent = defenseur.getTalent();
        try {
            for (int coup = 1; coup <= nombreDeCoups; coup++) {
                Resultat r = calculerCoup(attaquant, defenseur, capacite, terrain, ecransDefenseur, critique, coup);
                if (r.immunise || r.degatsParRoll.length == 0) return null;
                matrice[coup - 1] = r.degatsParRoll;
                if (lucidite) continue;
                if ("Endurance".equals(talent)) {
                    defenseur.modifierStage(Stat.DEFENSE, 1);
                } else if ("Sable Humide".equals(talent) && capacite.getType() == PokemonType.EAU) {
                    defenseur.modifierStage(Stat.DEFENSE, 2);
                } else if ("Armurouillée".equals(talent) && capacite.getCategorie() == Move.Categorie.PHYSIQUE) {
                    defenseur.modifierStage(Stat.DEFENSE, -1);
                }
            }
        } finally {
            defenseur.setStage(Stat.DEFENSE, defenseOrigine);
        }
        return matrice;
    }

    /** Probabilité de chaque nombre de coups (indice = nombre de coups). */
    private static double[] poidsNombreDeCoups(int[] coups) {
        double[] p = new double[coups[1] + 1];
        if (coups[0] == coups[1]) {
            p[coups[1]] = 1;
        } else if (coups[0] == 2 && coups[1] == 5) {
            // 2 et 3 coups : 35 % chacun, 4 et 5 coups : 15 % chacun
            p[2] = 0.35; p[3] = 0.35; p[4] = 0.15; p[5] = 0.15;
        } else {
            // Dé Pipé : 4 ou 5 coups à chances égales
            for (int k = coups[0]; k <= coups[1]; k++) p[k] = 1.0 / (coups[1] - coups[0] + 1);
        }
        return p;
    }

    /**
     * Total des coups ramené à 16 valeurs également probables, pour garder le
     * format des 16 jets : chaque coup a son propre jet (indépendants), le
     * nombre de coups suit ses probabilités. La 1re valeur est le minimum
     * absolu, la dernière le maximum absolu, les autres des quantiles.
     */
    static int[] repartitionTotale(int[][] matrice, double[] poids) {
        java.util.TreeMap<Integer, Double> somme = new java.util.TreeMap<>();
        somme.put(0, 1.0);
        java.util.TreeMap<Integer, Double> total = new java.util.TreeMap<>();
        for (int coup = 1; coup < poids.length && coup <= matrice.length; coup++) {
            java.util.TreeMap<Integer, Double> suivante = new java.util.TreeMap<>();
            int[] jets = matrice[coup - 1];
            for (Map.Entry<Integer, Double> e : somme.entrySet()) {
                for (int d : jets) suivante.merge(e.getKey() + d, e.getValue() / jets.length, Double::sum);
            }
            somme = suivante;
            if (poids[coup] > 0) {
                double p = poids[coup];
                for (Map.Entry<Integer, Double> e : somme.entrySet()) total.merge(e.getKey(), e.getValue() * p, Double::sum);
            }
        }
        int[] r = new int[16];
        r[0] = total.firstKey();
        r[15] = total.lastKey();
        double cumul = 0;
        int i = 1;
        for (Map.Entry<Integer, Double> e : total.entrySet()) {
            cumul += e.getValue();
            while (i < 15 && cumul >= (i + 0.5) / 16 - 1e-12) r[i++] = e.getKey();
            if (i >= 15) break;
        }
        while (i < 15) r[i++] = r[15];
        return r;
    }

    private static Resultat calculerCoup(Pokemon attaquant, Pokemon defenseur, Move capacite,
                                         Field terrain, Field.Ecrans ecransDefenseur, boolean critique, int coup) {

        if (capacite.estCapaciteDeStatut()) {
            return Resultat.sansDegats();
        }
        if (CAPACITES_TOUJOURS_CRITIQUES.contains(capacite.getNom())) {
            critique = true;
        }

        // Ball'Météo : change de type et double de puissance selon la météo
        capacite = capaciteEffective(capacite, terrain);
        Move avantTalent = capacite;
        capacite = capaciteApresTalent(capacite, attaquant);
        // Peau Céleste/Féérique/Gelée/Électrique, Normalise : x1,2 sur la puissance
        boolean bonusPeau = capacite != avantTalent && !"Hydrata-Son".equals(attaquant.getTalent());

        ModifierContext ctx = new ModifierContext(attaquant, defenseur, capacite, terrain, critique);
        ctx.coup = coup;

        // Puissance de la capacité avant modificateurs. Calculée en premier :
        // Technicien en dépend, et Façade pose ignorerPenaliteBrulure.
        int puissance = puissanceEffective(capacite, attaquant, defenseur, ctx, terrain.getMeteo());
        ctx.puissanceBase = puissance;
        if (bonusPeau) ctx.puissance(ModifierContext.ORDRE_PEAU, 4915);

        AbilityModifier talentAttaquant = AbilityModifier.pour(attaquant.getTalent());
        if (talentAttaquant != null) talentAttaquant.appliquerCoteAttaquant(ctx);
        ItemModifier objetAttaquant = ItemModifier.pour(attaquant.getObjet());
        if (objetAttaquant != null) objetAttaquant.appliquerCoteAttaquant(ctx);

        AbilityModifier talentDefenseur = AbilityModifier.pour(defenseur.getTalent());
        // Brise Moule/Turboblaze/Téravolt ignorent le talent défensif de la
        // cible (Garde Mystik, Lévitation, Filtre, Multi-écailles, Pare-Balles,
        // Anti-Bruit, etc. n'ont alors aucun effet) - SAUF si le défenseur
        // porte Garde-Talent, qui protège explicitement contre ce contournement.
        boolean ignoreTalentDefenseur = ("Brise Moule".equals(attaquant.getTalent())
            || "Turboblaze".equals(attaquant.getTalent())
            || "Téravolt".equals(attaquant.getTalent()))
            && !"Garde-Talent".equals(defenseur.getObjet());
        if (talentDefenseur != null && !ignoreTalentDefenseur) talentDefenseur.appliquerCoteDefenseur(ctx);
        ItemModifier objetDefenseur = ItemModifier.pour(defenseur.getObjet());
        if (objetDefenseur != null) objetDefenseur.appliquerCoteDefenseur(ctx);

        // Talents "de Ruine" (Gen 9) : réduisent une stat de -25% chez TOUS
        // les Pokémon sur le terrain SAUF leur porteur. Portée globale, donc
        // le porteur peut être l'attaquant OU le défenseur de ce calcul —
        // seul celui qui NE porte PAS le talent est affecté.
        boolean physique = capacite.getCategorie() == Move.Categorie.PHYSIQUE;
        // Choc Psy/Frappe Psy/Lame Ointe : catégorie SPÉCIALE mais utilisent
        // la Défense PHYSIQUE du défenseur : Épée du Fléau s'applique alors.
        String nomCapacite = capacite.getNom();
        boolean statDefUtiliseeEstPhysique = physique
            || "psyshock".equals(nomCapacite) || "psystrike".equals(nomCapacite)
            || "secretsword".equals(nomCapacite);

        if (statDefUtiliseeEstPhysique) {
            // Épée du Fléau (Chien-Pao) : -25% Défense de tous sauf le porteur.
            if ("Épée du Fléau".equals(attaquant.getTalent()) && !"Épée du Fléau".equals(defenseur.getTalent())) {
                ctx.defense(ModifierContext.ORDRE_FLEAU, 3072);
            }
        } else {
            // Perles du Fléau (Chi-Yu) : -25% Défense Spéciale de tous sauf le porteur.
            if ("Perles du Fléau".equals(attaquant.getTalent()) && !"Perles du Fléau".equals(defenseur.getTalent())) {
                ctx.defense(ModifierContext.ORDRE_FLEAU, 3072);
            }
        }
        if (physique) {
            // Tablettes du Fléau (Wo-Chien) : -25% Attaque de tous sauf le porteur.
            if ("Tablettes du Fléau".equals(defenseur.getTalent()) && !"Tablettes du Fléau".equals(attaquant.getTalent())) {
                ctx.attaque(ModifierContext.ORDRE_FLEAU, 3072);
            }
        } else {
            // Urne du Fléau (Ting-Lu) : -25% Attaque Spéciale de tous sauf le porteur.
            if ("Urne du Fléau".equals(defenseur.getTalent()) && !"Urne du Fléau".equals(attaquant.getTalent())) {
                ctx.attaque(ModifierContext.ORDRE_FLEAU, 3072);
            }
        }

        // Aura Sombre / Aura Fée (Yveltal/Xerneas) : x5448/4096 sur la
        // puissance du type pour tous, x0,75 si l'un des deux a Aura Brisée.
        boolean auraSombreActive = "Aura Sombre".equals(attaquant.getTalent())
            || "Aura Sombre".equals(defenseur.getTalent());
        boolean auraFeeActive = "Aura Fée".equals(attaquant.getTalent())
            || "Aura Fée".equals(defenseur.getTalent());
        boolean auraBrisee = "Aura Brisée".equals(attaquant.getTalent())
            || "Aura Brisée".equals(defenseur.getTalent());
        if ((auraSombreActive && capacite.getType() == PokemonType.TENEBRES)
                || (auraFeeActive && capacite.getType() == PokemonType.FEE)) {
            ctx.puissance(ModifierContext.ORDRE_AURA, auraBrisee ? 3072 : 5448);
        }

        if (ctx.immuniteType) return Resultat.immunise();

        double efficacite = calculerEfficaciteType(capacite, defenseur, attaquant);
        if (efficacite == 0.0) return Resultat.immunise();

        // Dégâts fixes : ignorent stats, boosts, STAB et efficacité (sauf immunité)
        Integer fixes = degatsFixes(capacite, attaquant);
        if (fixes != null) {
            int[] d = new int[16];
            java.util.Arrays.fill(d, Math.max(1, fixes));
            return Resultat.depuis(d, defenseur, efficacite, capacite);
        }

        if (puissance <= 0) {
            return Resultat.sansDegats();
        }

        appliquerModificateursConditionnels(ctx, efficacite, attaquant, defenseur);

        // Champs : x1,3 sur le type du champ si le lanceur touche le sol ;
        // Brumeux (Dragon) et Herbu (Séisme...) x0,5 si la cible touche le sol.
        if (estAuSol(attaquant) && terrain.multiplicateurTerrain(capacite.getType()) > 1.0) {
            ctx.puissance(ModifierContext.ORDRE_CHAMP, 5325);
        }
        if (multiplicateurTerrainDefensif(terrain, capacite, defenseur) < 1.0) {
            ctx.puissance(ModifierContext.ORDRE_CHAMP_DEFENSEUR, 2048);
        }

        // Écrans : x0,5, ignorés par un critique et par Infiltration
        boolean infiltration = "Infiltration".equals(attaquant.getTalent());
        if (!critique && !infiltration && ecransDefenseur != null
                && ecransDefenseur.multiplicateur(capacite.getCategorie()) < 1.0) {
            // En double, les écrans ne réduisent que d'un tiers (2732/4096)
            ctx.degatsFinal(ModifierContext.ORDRE_ECRANS, terrain.isCombatDouble() ? 2732 : 2048);
        }

        int puissanceFinale = (int) Math.max(1,
            ModifierContext.arrondiJeu(puissance * (double) ctx.chainePuissance() / 4096.0));

        Stat statOffensive = physique ? Stat.ATTAQUE : Stat.ATTAQUE_SPE;
        // Big Splash utilise la Défense de l'attaquant
        if ("bodypress".equals(nomCapacite)) {
            statOffensive = Stat.DEFENSE;
        }
        Stat statDefensive = physique ? Stat.DEFENSE : Stat.DEFENSE_SPE;
        // Choc Psy / Frappe Psy / Lame Ointe : capacités spéciales frappant la Défense physique
        // (contourne aussi le boost Déf. Spé. des types Roche sous tempête de sable)
        if ("psyshock".equals(nomCapacite) || "psystrike".equals(nomCapacite)
            || "secretsword".equals(nomCapacite)) {
            statDefensive = Stat.DEFENSE;
        }

        // Tricherie : l'Attaque du DÉFENSEUR (avec ses stages), mais les
        // modificateurs (objet, talent) et la brûlure restent ceux du lanceur.
        Pokemon sourceAttaque = "foulplay".equals(nomCapacite) ? defenseur : attaquant;
        int statA = calculerStatOffensiveEffective(sourceAttaque, attaquant, ctx, statOffensive, critique);
        int statD = calculerStatDefensiveEffective(defenseur, terrain, ctx, statDefensive, critique);

        int niveauTerme = (2 * attaquant.getNiveau()) / 5 + 2;
        long base = ((long) niveauTerme * puissanceFinale * statA) / Math.max(1, statD);
        base = base / 50 + 2;
        // Capacité de zone sur plusieurs cibles (double) : x0,75, avant la météo
        if (terrain.isCibleMultiple()) base = ModifierContext.arrondiJeu(base * 3072 / 4096.0);

        double meteo = terrain.multiplicateurMeteo(capacite.getType());
        // Hydrovapeur : x1,5 au soleil au lieu d'être divisée par deux
        if ("hydrosteam".equals(nomCapacite) && terrain.getMeteo() == Field.Meteo.SOLEIL) meteo = 1.5;
        if (meteo == 0.0) return Resultat.sansDegats();   // Feu sous pluie battante, Eau sous soleil intense
        if (meteo != 1.0) base = ModifierContext.arrondiJeu(base * (meteo > 1.0 ? 6144 : 2048) / 4096.0);
        if (critique) base = (long) Math.floor(base * 1.5);

        int stab = (int) Math.round(calculerSTAB(attaquant, capacite, ctx) * 4096);
        boolean brulure = attaquant.getStatut() == Pokemon.Statut.BRULURE && physique
            && !ctx.ignorerPenaliteBrulure;
        int modFinal = ctx.chaineFinale();

        int[] degats = new int[16];
        for (int i = 0; i < 16; i++) {
            long d = (base * (85 + i)) / 100;
            double apresStab = stab != 4096 ? d * stab / 4096.0 : d;
            d = (long) Math.floor(ModifierContext.arrondiJeu(apresStab) * efficacite);
            if (brulure) d = d / 2;
            d = ModifierContext.arrondiJeu(Math.max(1, d * (double) modFinal / 4096.0));
            degats[i] = (int) Math.max(1, d);
        }

        return Resultat.depuis(degats, defenseur, efficacite, capacite);
    }

    // Capacités multi-coups (id showdown -> {coups min, coups max})
    private static final Map<String, int[]> MULTI_COUPS = Map.ofEntries(
        // 2 coups fixes
        Map.entry("doublekick", new int[]{2, 2}),
        Map.entry("bonemerang", new int[]{2, 2}),
        Map.entry("doublehit", new int[]{2, 2}),
        Map.entry("dualwingbeat", new int[]{2, 2}),
        Map.entry("dragondarts", new int[]{2, 2}),
        Map.entry("geargrind", new int[]{2, 2}),
        Map.entry("twineedle", new int[]{2, 2}),
        Map.entry("dualchop", new int[]{2, 2}),
        Map.entry("twinbeam", new int[]{2, 2}),
        Map.entry("tachyoncutter", new int[]{2, 2}),
        // 3 coups fixes
        Map.entry("surgingstrikes", new int[]{3, 3}),
        Map.entry("tripledive", new int[]{3, 3}),
        Map.entry("triplekick", new int[]{3, 3}),
        Map.entry("tripleaxel", new int[]{3, 3}),
        // 2 à 5 coups
        Map.entry("bulletseed", new int[]{2, 5}),
        Map.entry("rockblast", new int[]{2, 5}),
        Map.entry("iciclespear", new int[]{2, 5}),
        Map.entry("pinmissile", new int[]{2, 5}),
        Map.entry("tailslap", new int[]{2, 5}),
        Map.entry("scaleshot", new int[]{2, 5}),
        Map.entry("furyswipes", new int[]{2, 5}),
        Map.entry("doubleslap", new int[]{2, 5}),
        Map.entry("furyattack", new int[]{2, 5}),
        Map.entry("spikecannon", new int[]{2, 5}),
        Map.entry("barrage", new int[]{2, 5}),
        Map.entry("cometpunch", new int[]{2, 5}),
        Map.entry("armthrust", new int[]{2, 5}),
        Map.entry("bonerush", new int[]{2, 5}),
        Map.entry("watershuriken", new int[]{2, 5}),
        // 10 coups
        Map.entry("populationbomb", new int[]{10, 10})
    );

    /**
     * Nombre de coups effectifs {min, max}.
     * Multi-Coups (Skill Link) : toujours le max.
     * Dé Pipé (Loaded Dice) : 4 à 5 coups pour les capacités 2-5.
     */
    private static int[] coupsEffectifs(Move capacite, Pokemon attaquant) {
        int[] base = MULTI_COUPS.get(capacite.getNom());
        if (base == null) return new int[]{1, 1};
        int min = base[0];
        int max = base[1];
        if (min != max) {
            if ("Multi-Coups".equals(attaquant.getTalent())) {
                min = max;
            } else if ("Dé Pipé".equals(attaquant.getObjet())) {
                min = Math.max(min, max - 1);
            }
        }
        return new int[]{min, max};
    }

    /** Vrai si la capacité frappe un nombre de coups fixe (1, Double Baston, Triple Axel...). */
    public static boolean nombreDeCoupsFixe(Move capacite, Pokemon attaquant) {
        int[] c = coupsEffectifs(capacite, attaquant);
        return c[0] == c[1];
    }

    /** Nombre maximal de coups d'une capacité (1 si mono-coup). Pour le recul par contact. */
    public static int nombreDeCoupsMax(Move capacite, Pokemon attaquant) {
        return coupsEffectifs(capacite, attaquant)[1];
    }

    /**
     * Capacités à dégâts fixes. Retourne null si la capacité n'en est pas une.
     * Riposte et Voile Miroir dépendent des dégâts reçus (imprévisibles), donc exclus.
     */
    private static Integer degatsFixes(Move capacite, Pokemon attaquant) {
        String nom = capacite.getNom();
        if (nom == null) return null;
        return switch (nom) {
            // Frappe Atlas / Ombre Nocturne : dégâts = niveau de l'attaquant
            case "seismictoss", "nightshade" -> attaquant.getNiveau();
            case "sonicboom" -> 20;
            case "dragonrage" -> 40;
            // Requiem Final : dégâts = PV actuels de l'attaquant (qui se met KO)
            case "finalgambit" -> attaquant.getPvActuels();
            default -> null;
        };
    }

    /**
     * Transforme la capacité si son type dépend du contexte.
     * Ball'Météo : Feu/Eau/Roche/Glace et puissance 100 selon la météo.
     */
    /**
     * Talents qui changent le type d'une capacité avant tout calcul (type,
     * STAB, efficacité) : Peau Céleste/Féérique/Gelée/Électrique (Normal ->
     * Vol/Fée/Glace/Électrik, x1.2), Normalise (tout -> Normal, x1.2),
     * Hydrata-Son (sonores -> Eau, sans bonus).
     */
    private static Move capaciteApresTalent(Move capacite, Pokemon attaquant) {
        String t = attaquant.getTalent();
        if (t == null || capacite.getPuissanceDeBase() <= 0) return capacite;
        PokemonType peau = switch (t) {
            case "Peau Céleste" -> PokemonType.VOL;
            case "Peau Féérique" -> PokemonType.FEE;
            case "Peau Gelée" -> PokemonType.GLACE;
            case "Peau Électrique" -> PokemonType.ELECTRIK;
            default -> null;
        };
        // Le x1,2 n'est pas appliqué ici : calculer() l'ajoute à la chaîne de
        // puissance quand la capacité a été transformée.
        if (peau != null && capacite.getType() == PokemonType.NORMAL) {
            return capacite.copieAvec(peau, capacite.getPuissanceDeBase());
        }
        if ("Normalise".equals(t)) return capacite.copieAvec(PokemonType.NORMAL, capacite.getPuissanceDeBase());
        if ("Hydrata-Son".equals(t) && AbilityModifier.CAPACITES_SON.contains(capacite.getNom())) {
            return capacite.copieAvec(PokemonType.EAU, capacite.getPuissanceDeBase());
        }
        return capacite;
    }

    private static Move capaciteEffective(Move capacite, Field terrain) {
        if (!"weatherball".equals(capacite.getNom())) return capacite;
        PokemonType nouveauType = switch (terrain.getMeteo()) {
            case SOLEIL, SOLEIL_INTENSE -> PokemonType.FEU;
            case PLUIE, PLUIE_INTENSE -> PokemonType.EAU;
            case SABLE -> PokemonType.ROCHE;
            case NEIGE -> PokemonType.GLACE;
            default -> null;
        };
        if (nouveauType == null) return capacite;
        return Move.builder("weatherball", nouveauType, capacite.getCategorie())
            .puissance(100).build();
    }

    /**
     * Puissance effective des capacités à puissance variable.
     * Les capacités variables ont une puissance de base de 0 dans les données
     * Showdown : sans ce calcul, elles affichaient zéro dégât.
     */
    private static int puissanceEffective(Move capacite, Pokemon attaquant, Pokemon defenseur,
                                           ModifierContext ctx, Field.Meteo meteo) {
        int puissance = capacite.getPuissanceDeBase();
        String nom = capacite.getNom();
        if (nom == null) return puissance;

        switch (nom) {
            case "solarbeam", "solarblade" -> {
                // Lance-Soleil / Lame Solaire : puissance divisée par deux
                // sous la pluie, le sable ou la neige
                if (meteo == Field.Meteo.PLUIE || meteo == Field.Meteo.PLUIE_INTENSE
                        || meteo == Field.Meteo.SABLE || meteo == Field.Meteo.NEIGE) {
                    puissance = puissance / 2;
                }
            }
            case "boltbeak", "fishiousrend" -> {
                // Prise de Bec / Branchicrok : double puissance (170) si
                // l'attaquant agit avant la cible (comparaison de vitesse).
                double vitAttaquant = vitesseEnCombat(attaquant, meteo);
                double vitDefenseur = vitesseEnCombat(defenseur, meteo);
                if (vitAttaquant > vitDefenseur) puissance = 170;
            }
            case "knockoff" -> {
                // Sabotage : x1.5 si le défenseur tient un objet
                // (un Cristal Z ne se retire pas : pas de bonus)
                if (defenseur.getObjet() != null && !"Cristal Z".equals(defenseur.getObjet())) {
                    ctx.puissance(ModifierContext.ORDRE_CAPACITE, 6144);
                }
            }
            // Lame Sainte, Attrition, Dark Lariat : ignorent les boosts de défense
            case "sacredsword", "chipaway", "darkestlariat" -> ctx.ignorerStagesDefenseur = true;
            case "ragefist" -> {
                // Poing de Colère : +50 par capacité offensive réellement
                // subie (max 6, plafond 350) - le compteur ne reset jamais
                // au switch, déjà géré comme tel sur l'attaquant.
                puissance = Math.min(350, 50 + 50 * attaquant.getCoupsRageFistSubis());
            }
            case "facade" -> {
                // Façade : x2 si brûlure, poison ou paralysie ; ignore la pénalité de brûlure
                Pokemon.Statut s = attaquant.getStatut();
                if (s == Pokemon.Statut.BRULURE || s == Pokemon.Statut.POISON
                    || s == Pokemon.Statut.POISON_GRAVE || s == Pokemon.Statut.PARALYSIE) {
                    ctx.puissance(ModifierContext.ORDRE_CAPACITE, 8192);
                }
                // Façade ignore la division par 2 de la brûlure dans tous les cas
                ctx.ignorerPenaliteBrulure = true;
            }
            case "hex" -> {
                // Châtiment : x2 si le défenseur a un statut
                if (defenseur.getStatut() != Pokemon.Statut.AUCUN) puissance *= 2;
            }
            case "gyroball" -> {
                // Gyroball : 25 x Vit. défenseur / Vit. attaquant + 1, max 150
                double vitAtt = Math.max(1, vitesseEnCombat(attaquant, meteo));
                double vitDef = vitesseEnCombat(defenseur, meteo);
                puissance = (int) Math.min(150, Math.floor(25.0 * vitDef / vitAtt) + 1);
                puissance = Math.max(1, puissance);
            }
            case "electroball" -> {
                // Boule Élek : paliers selon le ratio Vit. attaquant / Vit. défenseur
                double vitAtt = vitesseEnCombat(attaquant, meteo);
                double vitDef = Math.max(1, vitesseEnCombat(defenseur, meteo));
                double ratio = vitAtt / vitDef;
                if (ratio >= 4) puissance = 150;
                else if (ratio >= 3) puissance = 120;
                else if (ratio >= 2) puissance = 80;
                else if (ratio >= 1) puissance = 60;
                else puissance = 40;
            }
            case "lowkick", "grassknot" -> {
                // Balayage / Nœud Herbe : paliers selon le poids du défenseur (hg)
                double poids = poidsEffectif(defenseur);
                if (poids <= 0) puissance = 60; // poids inconnu : valeur médiane
                else if (poids >= 2000) puissance = 120;
                else if (poids >= 1000) puissance = 100;
                else if (poids >= 500) puissance = 80;
                else if (poids >= 250) puissance = 60;
                else if (poids >= 100) puissance = 40;
                else puissance = 20;
            }
            case "heavyslam", "heatcrash" -> {
                // Tacle Lourd / Tacle Feu : paliers selon le ratio de poids attaquant/défenseur
                double poidsAtt = poidsEffectif(attaquant);
                double poidsDef = poidsEffectif(defenseur);
                if (poidsAtt <= 0 || poidsDef <= 0) {
                    puissance = 80; // poids inconnu : valeur médiane
                } else {
                    double ratio = poidsAtt / poidsDef;
                    if (ratio >= 5) puissance = 120;
                    else if (ratio >= 4) puissance = 100;
                    else if (ratio >= 3) puissance = 80;
                    else if (ratio >= 2) puissance = 60;
                    else puissance = 40;
                }
            }
            case "return", "frustration" -> {
                // Retour / Frustration : bonheur inconnu, on suppose la puissance max
                puissance = 102;
            }
            case "hiddenpower" -> {
                // Puissance Cachée : 60 fixe depuis la 6G (type non déductible des IVs adverses)
                puissance = 60;
            }
            case "acrobatics" -> {
                // Acrobatie : x2 si l'attaquant n'a pas d'objet
                if (attaquant.getObjet() == null) puissance *= 2;
            }
            case "storedpower", "powertrip" -> {
                // Force Ajoutée / Total Contrôle : 20 + 20 par boost positif de l'attaquant
                int boosts = 0;
                for (Stat s : Stat.values()) {
                    if (s != Stat.PV) boosts += Math.max(0, attaquant.getStage(s));
                }
                puissance = 20 + 20 * boosts;
            }
            case "flail", "reversal" -> {
                // Fléau / Contre : paliers selon les PV restants de l'attaquant
                int pvMax = Math.max(1, attaquant.getPvMax());
                int p = (48 * attaquant.getPvActuels()) / pvMax;
                if (p >= 33) puissance = 20;
                else if (p >= 17) puissance = 40;
                else if (p >= 10) puissance = 80;
                else if (p >= 5) puissance = 100;
                else if (p >= 2) puissance = 150;
                else puissance = 200;
            }
            case "triplekick" -> {
                // Triple Pied : 10, 20 puis 30 selon le coup
                puissance = 10 * ctx.coup;
            }
            case "tripleaxel" -> {
                // Triple Axel : 20, 40 puis 60 selon le coup
                puissance = 20 * ctx.coup;
            }
            case "brine" -> {
                // Saumure : x2 si la cible a 50 % de ses PV ou moins
                if (defenseur.getPvActuels() * 2 <= defenseur.getPvMax()) ctx.puissance(ModifierContext.ORDRE_CAPACITE, 8192);
            }
            case "venoshock" -> {
                // Choc Venin : x2 si la cible est empoisonnée
                Pokemon.Statut s = defenseur.getStatut();
                if (s == Pokemon.Statut.POISON || s == Pokemon.Statut.POISON_GRAVE) {
                    ctx.puissance(ModifierContext.ORDRE_CAPACITE, 8192);
                }
            }
            case "barbbarrage" -> {
                // Multi-Toxik : puissance doublée si la cible est empoisonnée
                Pokemon.Statut s = defenseur.getStatut();
                if (s == Pokemon.Statut.POISON || s == Pokemon.Statut.POISON_GRAVE) puissance *= 2;
            }
            case "infernalparade" -> {
                // Cortège Funèbre : x2 si la cible a un statut (comme Châtiment)
                if (defenseur.getStatut() != Pokemon.Statut.AUCUN) puissance *= 2;
            }
            case "avalanche", "revenge", "payback" -> {
                // Avalanche / Vendetta / Représailles : x2 si l'attaquant agit
                // APRÈS la cible (supposé : la cible attaque). Ordre déduit de la
                // vitesse, inversé sous Distorsion - même hypothèse que Prise de Bec.
                double vitAtt = vitesseEnCombat(attaquant, meteo);
                double vitDef = vitesseEnCombat(defenseur, meteo);
                boolean distorsion = com.tropimon.tropicalc.battle.FieldTracker.isDistorsion();
                boolean apres = distorsion ? vitAtt > vitDef : vitAtt < vitDef;
                if (apres) puissance *= 2;
            }
            case "lastrespects" -> {
                // Hommage Posthume : 50 + 50 par coéquipier K.O. (dans l'équipe du lanceur)
                int ko = attaquant.getAlliesKo() >= 0 ? attaquant.getAlliesKo() : attaquant.isCampAdverse()
                    ? com.tropimon.tropicalc.battle.ObservationCollector.getNombreKoAdversaire()
                    : com.tropimon.tropicalc.battle.ObservationCollector.getNombreKoJoueur();
                puissance = Math.min(300, 50 + 50 * Math.max(0, ko));
            }
            case "risingvoltage" -> {
                // Monte-Tension : x2 sous Champ Électrifié si la cible touche le sol
                if (ctx.terrain.getTerrain() == Field.TypeTerrain.ELECTRIQUE && estAuSol(defenseur)) puissance *= 2;
            }
            case "expandingforce" -> {
                // Vaste Pouvoir : x1.5 sous Champ Psychique si le lanceur touche le sol
                if (ctx.terrain.getTerrain() == Field.TypeTerrain.PSYCHIQUE && estAuSol(attaquant)) {
                    ctx.puissance(ModifierContext.ORDRE_CAPACITE, 6144);
                }
            }
            case "mistyexplosion" -> {
                // Explo-Brume : x1.5 sous Champ Brumeux si le lanceur touche le sol
                if (ctx.terrain.getTerrain() == Field.TypeTerrain.BRUMEUX && estAuSol(attaquant)) {
                    ctx.puissance(ModifierContext.ORDRE_CAPACITE, 6144);
                }
            }
            case "psyblade" -> {
                // Lame Psychique : x1.5 sous Champ Électrifié
                if (ctx.terrain.getTerrain() == Field.TypeTerrain.ELECTRIQUE) puissance = puissance * 3 / 2;
            }
            case "eruption", "waterspout", "dragonenergy" -> {
                // Éruption / Giclédo / Draco-Énergie : 150 x PV restants / PV max
                int pvMax = Math.max(1, attaquant.getPvMax());
                puissance = Math.max(1, (150 * attaquant.getPvActuels()) / pvMax);
            }
            default -> { /* puissance de base inchangée */ }
        }
        return puissance;
    }

    /**
     * Vitesse en combat, Vent Arrière compris.
     *
     * Vent Arrière double la vitesse de TOUT un camp pendant 4 tours. C'est un
     * effet de côté, pas une propriété du Pokémon : la fonction ne peut pas le
     * déduire de p seul, le camp doit lui être passé. Les surcharges sans ce
     * paramètre supposent son absence.
     */
    public static double vitesseEnCombat(Pokemon p, Field.Meteo meteo, Field.TypeTerrain terrain,
                                         boolean ventArriere) {
        // Formule du jeu (Showdown, vérifiée par les tests) : stat avec
        // stages arrondie, puis Vent Arrière, talent et objet enchaînés en
        // 4096e avec un seul arrondi, puis la paralysie (x0,5 vers le bas).
        long v = appliquerStage(p.getStatCalculee(Stat.VITESSE), p.getStage(Stat.VITESSE));
        java.util.List<Integer> mods = new java.util.ArrayList<>();
        if (ventArriere) mods.add(8192);

        String talent = p.getTalent();
        boolean soleil = meteo == Field.Meteo.SOLEIL || meteo == Field.Meteo.SOLEIL_INTENSE;
        boolean pluie = meteo == Field.Meteo.PLUIE || meteo == Field.Meteo.PLUIE_INTENSE;
        boolean piedVeloce = "Pied Véloce".equals(talent) && p.getStatut() != Pokemon.Statut.AUCUN;
        if (("Chlorophylle".equals(talent) && soleil)
                || ("Glissade".equals(talent) && pluie)
                || ("Baigne Sable".equals(talent) && meteo == Field.Meteo.SABLE)
                || ("Chasse-Neige".equals(talent) && meteo == Field.Meteo.NEIGE)
                || ("Surfeur".equals(talent) && terrain == Field.TypeTerrain.ELECTRIQUE)
                // Délestage : x2 une fois son objet perdu (Herbe
                // Blanche, baie, Sabotage...) ; Kicklee et Brutalibré en random
                || ("Délestage".equals(talent) && p.isObjetPerdu() && p.getObjet() == null)) {
            mods.add(8192);
        } else if (piedVeloce) {
            // Pied Véloce : +50 % sous un statut, et ignore le malus de paralysie
            mods.add(6144);
        } else if (Stat.VITESSE == statLaPlusHaute(p) && estBoostParadox(p, meteo, terrain)) {
            mods.add(6144);
        }
        if ("Mouchoir Choix".equals(p.getObjet())) mods.add(6144);
        if ("Balle Fer".equals(p.getObjet())) mods.add(2048);
        if ("Départ Lent".equals(talent) && p.isDepartLentActif()) mods.add(2048);

        long m = 4096;
        for (int mod : mods) m = (m * mod + 2048) >> 12;
        m = Math.max(410, Math.min(131172, m));
        v = ModifierContext.arrondiJeu(v * (double) m / 4096.0);

        if (p.getStatut() == Pokemon.Statut.PARALYSIE && !piedVeloce) v = v * 50 / 100;
        return Math.max(0, v);
    }

    /**
     * Vitesse après le +1 de Turbo à la fin du tour, -1 si ce Pokémon n'a pas
     * Turbo ou est déjà à +6. ventArriere : encore actif au tour suivant ?
     */
    public static int vitesseApresTurbo(Pokemon p, Field.Meteo meteo, Field.TypeTerrain terrain, boolean ventArriere) {
        int stage = p.getStage(Stat.VITESSE);
        if (!"Turbo".equals(p.getTalent()) || stage >= 6) return -1;
        p.setStage(Stat.VITESSE, stage + 1);
        try {
            return (int) vitesseEnCombat(p, meteo, terrain, ventArriere);
        } finally {
            p.setStage(Stat.VITESSE, stage);
        }
    }

    /** Vitesse en combat sans Vent Arrière. */
    public static double vitesseEnCombat(Pokemon p, Field.Meteo meteo, Field.TypeTerrain terrain) {
        return vitesseEnCombat(p, meteo, terrain, false);
    }

    // Compatibilité : ancien appel sans terrain (Moteur Quark alors ignoré)
    public static double vitesseEnCombat(Pokemon p, Field.Meteo meteo) {
        return vitesseEnCombat(p, meteo, Field.TypeTerrain.AUCUN);
    }

    /**
     * Protosynthèse / Moteur Quark : +30% (+50% Vitesse) sur la stat la plus
     * haute du Pokémon si actif. Actif sous soleil intense (Protosynthèse) ou
     * terrain électrique (Moteur Quark) uniquement — le cas "activé une fois
     * via Énergie Booster puis persistant" n'est pas modélisé (nécessiterait
     * un suivi de consommation d'objet à usage unique, non disponible ici).
     */
    private static boolean estBoostParadox(Pokemon p, Field.Meteo meteo, Field.TypeTerrain terrain) {
        String talent = p.getTalent();
        if ("Proto-Synthèse".equals(talent)) {
            return meteo == Field.Meteo.SOLEIL_INTENSE || meteo == Field.Meteo.SOLEIL;
        }
        if ("Moteur Quark".equals(talent)) {
            return terrain == Field.TypeTerrain.ELECTRIQUE;
        }
        return false;
    }

    /** La stat (hors PV) avec la plus haute valeur calculée (avant stages). */
    private static Stat statLaPlusHaute(Pokemon p) {
        Stat meilleure = Stat.ATTAQUE;
        int max = -1;
        for (Stat s : new Stat[]{Stat.ATTAQUE, Stat.DEFENSE, Stat.ATTAQUE_SPE, Stat.DEFENSE_SPE, Stat.VITESSE}) {
            int v = p.getStatCalculee(s);
            if (v > max) {
                max = v;
                meilleure = s;
            }
        }
        return meilleure;
    }

    /**
     * Modificateur Protosynthèse / Moteur Quark (et Pouls Orichalque / Moteur
     * Hadron) applicable à une stat offensive ou défensive, en 4096e.
     * 4096 = aucun effet.
     */
    private static int modParadoxe(Pokemon p, Stat stat, Field terrain) {
        // Pouls Orichalque (Attaque, soleil) / Moteur Hadron (Attaque
        // Spéciale, Champ Électrifié) : toujours la même stat, x5461/4096.
        String talent = p.getTalent();
        boolean soleilActif = terrain.getMeteo() == Field.Meteo.SOLEIL
            || terrain.getMeteo() == Field.Meteo.SOLEIL_INTENSE;
        if ("Pouls Orichalque".equals(talent) && stat == Stat.ATTAQUE && soleilActif) {
            return 5461;
        }
        if ("Moteur Hadron".equals(talent) && stat == Stat.ATTAQUE_SPE
                && terrain.getTerrain() == Field.TypeTerrain.ELECTRIQUE) {
            return 5461;
        }
        if (stat == Stat.VITESSE || stat != statLaPlusHaute(p)) return 4096;
        if (!estBoostParadox(p, terrain.getMeteo(), terrain.getTerrain())) return 4096;
        // Protosynthèse / Moteur Quark : x5325/4096 (~1,3) sur la stat la
        // plus haute hors Vitesse (la Vitesse, x1,5, est gérée à part).
        return 5325;
    }

    private static int ordreParadoxe(Pokemon p) {
        String t = p.getTalent();
        return "Pouls Orichalque".equals(t) || "Moteur Hadron".equals(t)
            ? ModifierContext.ORDRE_ORICHALQUE : ModifierContext.ORDRE_PARADOXE;
    }

    /** Poids en hectogrammes, modifié par Heavy Metal, Light Metal et Pierrallégée. */
    private static double poidsEffectif(Pokemon p) {
        double poids = p.getPoidsHg();
        if (poids <= 0) return 0;
        String talent = p.getTalent();
        if ("Heavy Metal".equals(talent)) poids *= 2.0;
        if ("Light Metal".equals(talent)) poids *= 0.5;
        if ("Pierrallégée".equals(p.getObjet())) poids *= 0.5;
        return Math.max(1, poids);
    }

    public static double calculerEfficaciteType(Move capacite, Pokemon defenseur, Pokemon attaquant) {
        if (capacite.getType() == PokemonType.STELLAIRE) {
            return defenseur.isTeracristallise() ? 2.0 : 1.0;
        }

        // Ballon : immunise le porteur au Sol tant qu'il le tient (mais pas
        // contre Mille Flèches, qui ignore explicitement ce genre d'immunité)
        if (capacite.getType() == PokemonType.SOL
                && "Ballon".equals(defenseur.getObjet())
                && !"thousandarrows".equals(capacite.getNom())) {
            return 0.0;
        }

        // Lyophilisation (Freeze-Dry) : toujours super efficace contre l'Eau,
        // même si ce type résiste normalement à la Glace. Le reste du calcul
        // (double type, résistances additionnelles) suit la table normale.
        if ("freezedry".equals(capacite.getNom())) {
            PokemonType t1 = defenseur.getTypeDefenseurEffectif1();
            PokemonType t2 = defenseur.getTypeDefenseurEffectif2();
            double eff1 = (t1 == PokemonType.EAU) ? 2.0 : capacite.getType().efficaciteContre(t1);
            if (t2 == null) return eff1;
            double eff2 = (t2 == PokemonType.EAU) ? 2.0 : capacite.getType().efficaciteContre(t2);
            return eff1 * eff2;
        }

        PokemonType t1 = defenseur.getTypeDefenseurEffectif1();
        PokemonType t2 = defenseur.getTypeDefenseurEffectif2();

        // Mille Flèches : touche les types Vol comme s'ils n'étaient pas
        // immunisés au Sol (son effet signature), reste du calcul inchangé
        if ("thousandarrows".equals(capacite.getNom())) {
            double eff1 = (t1 == PokemonType.VOL) ? 1.0 : capacite.getType().efficaciteContre(t1);
            if (t2 == null) return eff1;
            double eff2 = (t2 == PokemonType.VOL) ? 1.0 : capacite.getType().efficaciteContre(t2);
            return eff1 * eff2;
        }

        // Œil Révélateur (Ursaking Lune Vermeille) : les capacités Normal et
        // Combat de son porteur touchent les Spectre de façon neutre (1.0x),
        // au lieu de l'immunité totale habituelle. Le reste du calcul (autre
        // type du défenseur) suit la table normale.
        // Querelleur (Scrappy) : même effet sur les Spectre (Kangourex, Tauros)
        boolean oeilRevelateur = ("Œil Révélateur".equals(attaquant.getTalent()) || "Querelleur".equals(attaquant.getTalent()))
            && (capacite.getType() == PokemonType.NORMAL || capacite.getType() == PokemonType.COMBAT);
        if (oeilRevelateur) {
            double eff1 = (t1 == PokemonType.SPECTRE) ? 1.0 : capacite.getType().efficaciteContre(t1);
            if (t2 == null) return eff1;
            double eff2 = (t2 == PokemonType.SPECTRE) ? 1.0 : capacite.getType().efficaciteContre(t2);
            return eff1 * eff2;
        }

        return capacite.getType().efficaciteContre(t1, t2);
    }

    private static void appliquerModificateursConditionnels(ModifierContext ctx, double efficacite,
                                                              Pokemon attaquant, Pokemon defenseur) {
        if (efficacite > 1.0) {
            if ("Ceinture Pro".equals(attaquant.getObjet())) {
                ctx.degatsFinal(ModifierContext.ORDRE_OBJET, 4915);
            }
            // Turbo-Charge / Électro-Dérive : x1.33 sur un coup super efficace
            String nomCap = ctx.capacite.getNom();
            if ("collisioncourse".equals(nomCap) || "electrodrift".equals(nomCap)) {
                ctx.puissance(ModifierContext.ORDRE_CAPACITE, 5461);
            }
            if ("Cérébro-Force".equals(attaquant.getTalent())) {
                ctx.degatsFinal(ModifierContext.ORDRE_TALENT_FINAL, 5120);
            }
            String talentDef = defenseur.getTalent();
            if ("Filtre".equals(talentDef) || "Solide Roc".equals(talentDef) || "Prisme-Armure".equals(talentDef)) {
                ctx.degatsFinal(ModifierContext.ORDRE_FILTRE, 3072);
            }
        } else if (efficacite > 0.0 && efficacite < 1.0) {
            if ("Lentiteintée".equals(attaquant.getTalent())) {
                ctx.degatsFinal(ModifierContext.ORDRE_TALENT_FINAL, 8192);
            }
        }
    }

    /**
     * Stat offensive : stat de base avec stages (un critique ignore les
     * stages négatifs), Agitation à part, puis la chaîne des modificateurs
     * d'attaque arrondie une fois. La brûlure n'est PAS appliquée ici : le
     * jeu divise les dégâts, pas l'Attaque.
     *
     * @param source Pokémon dont on lit la stat (le défenseur pour Tricherie)
     */
    private static int calculerStatOffensiveEffective(Pokemon source, Pokemon attaquant, ModifierContext ctx,
                                                        Stat stat, boolean critique) {
        int stage = source.getStage(stat);
        if (ctx.ignorerStagesAttaquant || (critique && stage < 0)) {
            stage = 0;
        }
        long valeur = appliquerStage(source.getStatCalculee(stat), stage);
        if (ctx.agitation) valeur = ModifierContext.arrondiJeu(valeur * 3 / 2.0);

        int paradoxe = modParadoxe(attaquant, stat, ctx.terrain);
        if (paradoxe != 4096) ctx.attaque(ordreParadoxe(attaquant), paradoxe);

        return (int) Math.max(1, ModifierContext.arrondiJeu(valeur * (double) ctx.chaineAttaque() / 4096.0));
    }

    private static int calculerStatDefensiveEffective(Pokemon defenseur, Field terrain, ModifierContext ctx,
                                                        Stat stat, boolean critique) {
        int stage = defenseur.getStage(stat);
        if (ctx.ignorerStagesDefenseur || (critique && stage > 0)) {
            stage = 0;
        }
        long valeur = appliquerStage(defenseur.getStatCalculee(stat), stage);

        // Sable : Déf. Spé. x1,5 des Roche ; Neige : Défense x1,5 des Glace
        if (terrain.getMeteo() == Field.Meteo.SABLE && stat == Stat.DEFENSE_SPE
            && defenseur.possedeType(PokemonType.ROCHE)) {
            valeur = ModifierContext.arrondiJeu(valeur * 3 / 2.0);
        }
        if (terrain.getMeteo() == Field.Meteo.NEIGE && stat == Stat.DEFENSE
            && defenseur.possedeType(PokemonType.GLACE)) {
            valeur = ModifierContext.arrondiJeu(valeur * 3 / 2.0);
        }

        int paradoxe = modParadoxe(defenseur, stat, terrain);
        if (paradoxe != 4096) ctx.defense(ModifierContext.ORDRE_PARADOXE, paradoxe);

        return (int) Math.max(1, ModifierContext.arrondiJeu(valeur * (double) ctx.chaineDefense() / 4096.0));
    }

    /** Stat modifiée par les stages, arrondie vers le bas comme dans le jeu. */
    private static long appliquerStage(int statBase, int stage) {
        if (stage >= 0) return (long) statBase * (2 + stage) / 2;
        return (long) statBase * 2 / (2 - stage);
    }

    private static double calculerSTAB(Pokemon attaquant, Move capacite, ModifierContext ctx) {
        PokemonType typeCapacite = capacite.getType();

        // Protéen / Libéro : l'attaquant prend le type de son attaque → STAB garanti.
        // Depuis la Gen 9, ce déclenchement n'a lieu QU'UNE SEULE FOIS par entrée
        // sur le terrain (sur le premier coup joué) - le Pokémon reste ensuite
        // bloqué sur ce type jusqu'à ce qu'il sorte et revienne. Miascarade/
        // Pyrobut/Amphinobi sont les 3 SEULES espèces où ce talent caché est
        // quasi-systématiquement joué en compétitif : on assume le STAB garanti
        // TANT QU'AUCUN changement de type réel n'a encore été OBSERVÉ pour ce
        // séjour sur le terrain (isTypesModifies()) - dès qu'un coup a révélé
        // son vrai type via TypeTracker, on arrête de deviner et on utilise ce
        // type réel normalement (STAB seulement si le type de la capacité
        // correspond vraiment, comme pour n'importe quel autre Pokémon).
        String talent = attaquant.getTalent();
        // Une fois son type changé (déjà déclenché ce séjour), plus de STAB
        // automatique, même talent connu : Amphinobi resté Eau après Surf, son
        // Vibrobscur n'avait plus de bonus de type (logs du 22/10).
        boolean proteen = !attaquant.isTypesModifies()
            && ("Protéen".equals(talent) || "Libéro".equals(talent)
                || ESPECES_PROTEEN_LIBERO_QUASI_CERTAIN.contains(attaquant.getEspece()));

        boolean typeOriginal = attaquant.possedeType(typeCapacite) || proteen;

        if (attaquant.isTeracristallise()) {
            PokemonType tera = attaquant.getTeraType();
            if (tera != null && typeCapacite == tera) {
                if (typeOriginal) return ctx.stabAugmente ? 2.25 : 2.0;
                return ctx.stabAugmente ? 2.0 : 1.5;
            }
            if (typeOriginal) return ctx.stabAugmente ? 2.0 : 1.5;
            return 1.0;
        }

        if (typeOriginal) return ctx.stabAugmente ? 2.0 : 1.5;
        return 1.0;
    }

    public static boolean estAuSol(Pokemon p) {
        if (p.possedeType(PokemonType.VOL)) return false;
        if ("Lévitation".equals(p.getTalent())) return false;
        return !"Ballon".equals(p.getObjet());
    }

    /**
     * Multiplicateur défensif du terrain : dépend du sol du DÉFENSEUR,
     * pas de l'attaquant (contrairement au boost de type Élec/Herbu/Psy).
     * Champ Brumeux : Dragon x0.5. Champ Herbu : Séisme/Ébranlement/Amplitude x0.5.
     */
    private static double multiplicateurTerrainDefensif(Field terrain, Move capacite, Pokemon defenseur) {
        if (!estAuSol(defenseur)) return 1.0;
        if (terrain.getTerrain() == Field.TypeTerrain.BRUMEUX
            && capacite.getType() == PokemonType.DRAGON) {
            return 0.5;
        }
        if (terrain.getTerrain() == Field.TypeTerrain.HERBU) {
            String nom = capacite.getNom();
            if ("earthquake".equals(nom) || "bulldoze".equals(nom) || "magnitude".equals(nom)) {
                return 0.5;
            }
        }
        return 1.0;
    }
}
