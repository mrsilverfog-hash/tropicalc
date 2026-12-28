package com.tropimon.tropicalc.battle;

import com.tropimon.tropicalc.calc.Field;
import net.minecraft.text.Text;
import net.minecraft.text.TranslatableTextContent;

public final class FieldTracker {

    private FieldTracker() {
    }

    /**
     * Vrai si le Pokémon actif d'un des deux camps porte la Roche qui
     * prolonge cette météo à 8 tours (approximation : vérifie les deux
     * actifs sans savoir précisément lequel a lancé la capacité météo).
     */
    private static boolean rocheAllongeMeteo(Field.Meteo meteo) {
        String rocheAttendue = switch (meteo) {
            case SOLEIL -> "Roche Chaude";
            case PLUIE -> "Roche Humide";
            case SABLE -> "Roche Lisse";
            case NEIGE -> "Roche Glacée";
            default -> null;
        };
        if (rocheAttendue == null) return false;
        try {
            com.tropimon.tropicalc.calc.Pokemon joueur = BattleStateTracker.getJoueurActifDepuisEquipe();
            com.tropimon.tropicalc.calc.Pokemon adversaire = BattleStateTracker.getAdversaireActif();
            return (joueur != null && rocheAttendue.equals(joueur.getObjet()))
                || (adversaire != null && rocheAttendue.equals(adversaire.getObjet()));
        } catch (Exception e) {
            return false;
        }
    }

    /** 5 tours par défaut, 8 si l'un des deux actifs porte Lumargile. */
    private static int dureeEcran() {
        try {
            com.tropimon.tropicalc.calc.Pokemon joueur = BattleStateTracker.getJoueurActifDepuisEquipe();
            com.tropimon.tropicalc.calc.Pokemon adversaire = BattleStateTracker.getAdversaireActif();
            boolean argile = (joueur != null && "Lumargile".equals(joueur.getObjet()))
                || (adversaire != null && "Lumargile".equals(adversaire.getObjet()));
            return argile ? 8 : 5;
        } catch (Exception e) {
            return 5;
        }
    }

    private static int dureeTerrain() {
        try {
            com.tropimon.tropicalc.calc.Pokemon joueur = BattleStateTracker.getJoueurActifDepuisEquipe();
            com.tropimon.tropicalc.calc.Pokemon adversaire = BattleStateTracker.getAdversaireActif();
            boolean champduit = (joueur != null && "Champ'Duit".equals(joueur.getObjet()))
                || (adversaire != null && "Champ'Duit".equals(adversaire.getObjet()));
            return champduit ? 8 : 5;
        } catch (Exception e) {
            return 5;
        }
    }

    private static Field.Meteo meteoActive = Field.Meteo.AUCUNE;
    private static Field.TypeTerrain terrainActif = Field.TypeTerrain.AUCUN;
    private static boolean distorsion = false;

    private static boolean reflectJoueur = false;
    private static boolean lightScreenJoueur = false;
    private static boolean auroraVeilJoueur = false;
    private static boolean reflectAdversaire = false;
    private static boolean lightScreenAdversaire = false;
    private static boolean auroraVeilAdversaire = false;

    private static boolean substituteJoueur = false;
    private static boolean substituteAdversaire = false;
    private static boolean relaisJoueur = false;          // Relais lancé : le Clone passe au suivant
    private static boolean relaisAdversaire = false;

    /** Nombre de tours restants avant l'impact - 0 si aucune Prescience en vol. */
    private static int futureSightJoueurTours = 0;      // va me toucher
    private static int futureSightAdversaireTours = 0;  // va toucher l'adversaire

    private static final com.tropimon.tropicalc.calc.ResteClone RESTE_CLONE_JOUEUR = new com.tropimon.tropicalc.calc.ResteClone();
    private static final com.tropimon.tropicalc.calc.ResteClone RESTE_CLONE_ADVERSAIRE = new com.tropimon.tropicalc.calc.ResteClone();

    /** Ce qu'il reste de mon Clone ou du sien. */
    public static com.tropimon.tropicalc.calc.ResteClone getResteClone(boolean joueur) {
        return joueur ? RESTE_CLONE_JOUEUR : RESTE_CLONE_ADVERSAIRE;
    }
    public static boolean joueurAUnClone() { return substituteJoueur; }
    public static boolean adversaireAUnClone() { return substituteAdversaire; }
    public static int getFutureSightJoueurTours() { return futureSightJoueurTours; }
    public static int getFutureSightAdversaireTours() { return futureSightAdversaireTours; }

    /**
     * Espèce présumée avoir posé l'écran adverse actif, capturée au moment
     * du sidestart (le Pokémon adverse actif à cet instant en est
     * l'auteur quasi-certain, puisque c'est lui qui vient d'agir ce tour).
     * Sert uniquement à l'inférence Lumargile ci-dessous - ne
     * remplace pas un vrai suivi de propriétaire, non disponible dans ce
     * message précis.
     */
    private static String poseurEcranAdversaire = null;

    /** Évite de réappliquer la correction Lumargile en boucle une fois faite pour cet écran. */
    private static boolean correctionArgilePouvoirAppliquee = false;

    private static int toursTerrainRestants = 0;
    /** Même principe que poseurEcranAdversaire, mais pour le terrain (peut être posé par n'importe quel camp). */
    private static String poseurTerrainAdversaire = null;
    private static boolean correctionChampDuitAppliquee = false;
    // Messages de tour reçus depuis le début du champ en cours, et durée
    // supposée au départ (5, ou 8 si Champ'Duit déjà connu).
    private static int toursDepuisDebutTerrain = 0;
    private static int dureeTerrainInitiale = 5;

    public static int getToursTerrainRestants() { return toursTerrainRestants; }

    // Pièges d'entrée (côté joueur = posés par l'adversaire, subis par le joueur)
    private static boolean stealthRockJoueur = false;
    private static boolean stealthRockAdversaire = false;
    private static int spikesJoueur = 0;          // 0 à 3 couches
    private static int spikesAdversaire = 0;
    private static int toxicSpikesJoueur = 0;     // 0 à 2 couches
    private static int toxicSpikesAdversaire = 0;
    private static boolean stickyWebJoueur = false;
    private static boolean stickyWebAdversaire = false;

    // ------------------------------------------------------------------
    // Durées pour le HUD (points des tours restants)
    // ------------------------------------------------------------------

    /**
     * Durée d'un effet en tours. Posé par une capacité, il compte le tour en
     * cours (Mur Lumière au tour T : actif T..T+4) ; posé entre deux tours
     * (talent à l'entrée), le message de tour suivant ne le décompte pas.
     * S'il dure au-delà de 5 tours sans message de fin, c'est un objet qui
     * le prolonge (Roche, Lumargile, Champ'Duit) : il passe à 8.
     */
    public static final class Duree {
        private int total = 0;          // 0 = inactif
        private int tours = 0;          // messages de tour (ou fins de tour de météo) depuis le début
        private boolean parCoup = true;

        void demarrer(int t, boolean coup) { total = t; tours = 0; parCoup = coup; }
        void arreter() { total = 0; tours = 0; }
        void tour() {
            if (total <= 0) return;
            tours++;
            if (bruts() <= 0 && total < 8) total = 8;
        }
        private int bruts() { return total - tours + (parCoup ? 0 : 1); }
        public boolean actif() { return total > 0; }
        /** Tours restants, tour en cours compris (au moins 1 tant qu'il est actif). */
        public int restants() { return total <= 0 ? 0 : Math.max(1, Math.min(total, bruts())); }
        public int total() { return total; }
        void copierDe(Duree d) { total = d.total; tours = d.tours; parCoup = d.parCoup; }
    }

    private static final Duree D_METEO = new Duree();
    private static final Duree D_TERRAIN = new Duree();
    private static final Duree D_DISTORSION = new Duree();
    private static final Duree D_VENT_JOUEUR = new Duree(), D_VENT_ADV = new Duree();
    private static final Duree D_PROTECTION_JOUEUR = new Duree(), D_PROTECTION_ADV = new Duree();
    private static final Duree D_MUR_JOUEUR = new Duree(), D_MUR_ADV = new Duree();
    private static final Duree D_VOILE_JOUEUR = new Duree(), D_VOILE_ADV = new Duree();

    public static Duree dureeMeteo() { return D_METEO; }
    public static Duree dureeTerrainActif() { return D_TERRAIN; }
    public static Duree dureeDistorsion() { return D_DISTORSION; }
    public static Duree dureeVentArriere(boolean joueur) { return joueur ? D_VENT_JOUEUR : D_VENT_ADV; }
    public static Duree dureeProtection(boolean joueur) { return joueur ? D_PROTECTION_JOUEUR : D_PROTECTION_ADV; }
    public static Duree dureeMurLumiere(boolean joueur) { return joueur ? D_MUR_JOUEUR : D_MUR_ADV; }
    public static Duree dureeVoileAurore(boolean joueur) { return joueur ? D_VOILE_JOUEUR : D_VOILE_ADV; }

    public static boolean isStealthRockAdversaire() { return stealthRockAdversaire; }
    public static int getSpikesAdversaire() { return spikesAdversaire; }
    public static int getToxicSpikesAdversaire() { return toxicSpikesAdversaire; }
    public static boolean isStickyWebAdversaire() { return stickyWebAdversaire; }

    // Le message précédent était-il une capacité (effet posé pendant le tour)
    // ou une entrée / un talent / un début de tour (posé entre deux tours) ?
    private static boolean dernierMessageCoup = false;

    public static void traiterMessage(Text message) {
        if (message == null) return;
        // Prescience sans cible (Pokémon K.O. sur la position visée) : le
        // jeu envoie un simple texte « |-hint|Future Sight did not hit... »
        // au lieu de end.futuresight. Sans ça la ligne restait affichée.
        if (!(message.getContent() instanceof TranslatableTextContent)) {
            String brut = message.getString();
            if (brut != null && brut.contains("Future Sight did not hit")) {
                if (futureSightAdversaireTours > 0 && futureSightAdversaireTours <= 1) {
                    futureSightAdversaireTours = 0;
                    ObservationCollector.abandonnerPrescience(true);
                }
                if (futureSightJoueurTours > 0 && futureSightJoueurTours <= 1) {
                    futureSightJoueurTours = 0;
                    ObservationCollector.abandonnerPrescience(false);
                }
            }
            return;
        }
        TranslatableTextContent contenu = (TranslatableTextContent) message.getContent();
        String cle = contenu.getKey();
        if (cle == null) return;
        // Change-Côté utilisé au message précédent : échange sauf s'il a échoué
        if (echangeEnAttente) {
            echangeEnAttente = false;
            if (!cle.equals("cobblemon.battle.fail") && !cle.equals("cobblemon.battle.missed")) echangerCotes();
        }
        boolean poseParCoup = dernierMessageCoup;
        if (cle.equals("cobblemon.battle.used_move") || cle.equals("cobblemon.battle.used_move_on")) {
            dernierMessageCoup = true;
        } else if (cle.equals("cobblemon.battle.turn") || cle.startsWith("cobblemon.battle.switch.")
                || cle.startsWith("cobblemon.battle.ability.") || cle.startsWith("cobblemon.battle.dragged_out")) {
            dernierMessageCoup = false;
        }

        // Distorsion (Trick Room)
        if (cle.equals("cobblemon.battle.fieldstart.trickroom")) {
            distorsion = true;
            D_DISTORSION.demarrer(5, poseParCoup);
            return;
        }
        if (cle.equals("cobblemon.battle.fieldend.trickroom")) {
            distorsion = false;
            D_DISTORSION.arreter();
            return;
        }

        // Météo
        if (cle.startsWith("cobblemon.battle.weather.")) {
            String reste = cle.substring("cobblemon.battle.weather.".length());
            String[] parties = reste.split("\\.");
            if (parties.length != 2) return;
            String type = parties[0];
            String action = parties[1];

            if ("end".equals(action)) {
                meteoActive = Field.Meteo.AUCUNE;
                toursMeteoRestants = 0;
                D_METEO.arreter();
            } else if ("start".equals(action) || "upkeep".equals(action)) {
                Field.Meteo nouvelle = switch (type) {
                    case "raindance" -> Field.Meteo.PLUIE;
                    case "sunnyday" -> Field.Meteo.SOLEIL;
                    case "sandstorm" -> Field.Meteo.SABLE;
                    case "snow", "snowscape", "hail" -> Field.Meteo.NEIGE;
                    case "primordialsea" -> Field.Meteo.PLUIE_INTENSE;
                    case "desolateland" -> Field.Meteo.SOLEIL_INTENSE;
                    default -> meteoActive;
                };
                // 5 tours au déclenchement, 8 si le lanceur porte la Roche
                // adéquate (approximation : on regarde les deux actifs, un
                // faux positif nécessiterait l'autre camp à porter la même
                // roche sans avoir lancé la météo - cas marginal). Les
                // upkeep ne réarment pas.
                if ("start".equals(action) && nouvelle != meteoActive) {
                    toursMeteoRestants = rocheAllongeMeteo(nouvelle) ? 8 : 5;
                }
                // Points du HUD : chaque « upkeep » est une fin de tour avec la
                // météo (4 pour 5 tours, 7 pour 8 avec la roche)
                if ("start".equals(action)) D_METEO.demarrer(rocheAllongeMeteo(nouvelle) ? 8 : 5, true);
                else if (!D_METEO.actif()) D_METEO.demarrer(5, true);   // déjà là à notre arrivée
                else D_METEO.tour();
                meteoActive = nouvelle;
            }
            return;
        }

        // Écrans
        if (cle.startsWith("cobblemon.battle.sidestart.") || cle.startsWith("cobblemon.battle.sideend.")) {
            boolean debut = cle.startsWith("cobblemon.battle.sidestart.");
            String reste = cle.substring(debut
                ? "cobblemon.battle.sidestart.".length()
                : "cobblemon.battle.sideend.".length());
            String[] parties = reste.split("\\.");
            if (parties.length != 2) return;
            boolean allie = "ally".equals(parties[0]);
            String effet = parties[1];

            switch (effet) {
                case "reflect" -> {
                    if (allie) { reflectJoueur = debut; if (debut) toursEcransJoueurRestants = dureeEcran(); }
                    else { reflectAdversaire = debut; if (debut) { toursEcransAdversaireRestants = dureeEcran(); capturerPoseurEcran(); } }
                    majDuree(allie ? D_PROTECTION_JOUEUR : D_PROTECTION_ADV, debut, dureeEcran(), poseParCoup);
                }
                case "lightscreen" -> {
                    if (allie) { lightScreenJoueur = debut; if (debut) toursEcransJoueurRestants = dureeEcran(); }
                    else { lightScreenAdversaire = debut; if (debut) { toursEcransAdversaireRestants = dureeEcran(); capturerPoseurEcran(); } }
                    majDuree(allie ? D_MUR_JOUEUR : D_MUR_ADV, debut, dureeEcran(), poseParCoup);
                }
                case "auroraveil" -> {
                    if (allie) { auroraVeilJoueur = debut; if (debut) toursEcransJoueurRestants = dureeEcran(); }
                    else { auroraVeilAdversaire = debut; if (debut) { toursEcransAdversaireRestants = dureeEcran(); capturerPoseurEcran(); } }
                    majDuree(allie ? D_VOILE_JOUEUR : D_VOILE_ADV, debut, dureeEcran(), poseParCoup);
                }
                case "tailwind" -> {
                    // Vent Arrière : x2 vitesse pour tout le camp, 4 tours. Même
                    // famille de messages que les écrans et les pièges, donc suivi
                    // par camp avec sa durée réelle plutôt que déduit d'un
                    // comportement. Nom d'effet non capturé dans les logs
                    // disponibles : déduit de la convention des autres (reflect,
                    // lightscreen, stealthrock...), à confirmer en jeu.
                    if (allie) {
                        tailwindJoueur = debut;
                        toursTailwindJoueurRestants = debut ? 4 : 0;
                    } else {
                        tailwindAdversaire = debut;
                        toursTailwindAdversaireRestants = debut ? 4 : 0;
                    }
                    majDuree(allie ? D_VENT_JOUEUR : D_VENT_ADV, debut, 4, poseParCoup);
                }
                case "stealthrock" -> {
                    if (allie) stealthRockJoueur = debut; else stealthRockAdversaire = debut;
                }
                case "spikes" -> {
                    if (allie) spikesJoueur = debut ? Math.min(3, spikesJoueur + 1) : 0;
                    else spikesAdversaire = debut ? Math.min(3, spikesAdversaire + 1) : 0;
                }
                case "toxicspikes" -> {
                    if (allie) toxicSpikesJoueur = debut ? Math.min(2, toxicSpikesJoueur + 1) : 0;
                    else toxicSpikesAdversaire = debut ? Math.min(2, toxicSpikesAdversaire + 1) : 0;
                }
                case "stickyweb" -> {
                    if (allie) stickyWebJoueur = debut; else stickyWebAdversaire = debut;
                }
            }
            return;
        }

        // Le Clone disparaît quand son porteur quitte le terrain (sauf Relais,
        // qui le transmet). Log du 13/10 : le Clone de Trioxhydre restait
        // « actif » pour tous mes Pokémon suivants, et chaque coup reçu était
        // ignoré comme « touché sur un Clone ».
        if (cle.equals("cobblemon.battle.used_move") || cle.equals("cobblemon.battle.used_move_on")) {
            Object[] a = contenu.getArgs();
            if (a.length > 1) {
                String coup = String.valueOf(a[1]).toLowerCase();
                if (coup.contains("batonpass")) {
                    Boolean adv = ObservationCollector.determinerAttaquant(MoveUseTracker.extraireProprietaire(a[0]));
                    if (adv != null) { if (adv) relaisAdversaire = true; else relaisJoueur = true; }
                }
            }
        }
        if (cle.startsWith("cobblemon.battle.switch.self") || cle.startsWith("cobblemon.battle.withdraw.self")) {
            if (!relaisJoueur) substituteJoueur = false;
            if (cle.startsWith("cobblemon.battle.switch.self")) relaisJoueur = false;
        } else if (cle.startsWith("cobblemon.battle.switch.other") || cle.startsWith("cobblemon.battle.withdraw.other")) {
            if (!relaisAdversaire) substituteAdversaire = false;
            if (cle.startsWith("cobblemon.battle.switch.other")) relaisAdversaire = false;
        } else if (cle.startsWith("cobblemon.battle.dragged_out")) {
            Boolean adv = ObservationCollector.determinerAttaquant(MoveUseTracker.extraireProprietaire(
                contenu.getArgs().length > 0 ? contenu.getArgs()[0] : null));
            if (Boolean.TRUE.equals(adv)) substituteAdversaire = false;
            else if (Boolean.FALSE.equals(adv)) substituteJoueur = false;
        }

        // Clone (Substitute) : le porteur est directement l'argument, jamais
        // une cible - déclenché par sa propre capacité, sur lui-même.
        if (cle.equals("cobblemon.battle.start.substitute") || cle.equals("cobblemon.battle.end.substitute")) {
            String poseur = MoveUseTracker.extraireProprietaire(contenu.getArgs().length > 0 ? contenu.getArgs()[0] : null);
            Boolean estAdversaire = ObservationCollector.determinerAttaquant(poseur);
            if (estAdversaire == null) return;
            boolean actif = cle.endsWith("start.substitute");
            if (estAdversaire) substituteAdversaire = actif; else substituteJoueur = actif;
            if (actif) getResteClone(!estAdversaire).neuf();
            return;
        }

        // Prescience (Future Sight) : frappe le Pokémon qui occupe la
        // position visée 2 tours après le lancement, PAS forcément celui
        // ciblé au départ (un switch entre-temps change la cible réelle -
        // confirmé par observation directe). L'indicateur ne nomme donc
        // jamais de cible précise, juste "dans X tours".
        if (cle.equals("cobblemon.battle.start.futuresight")) {
            String lanceur = MoveUseTracker.extraireProprietaire(contenu.getArgs().length > 0 ? contenu.getArgs()[0] : null);
            Boolean estAdversaire = ObservationCollector.determinerAttaquant(lanceur);
            if (estAdversaire == null) return;
            // Le lanceur est CELUI qui a envoyé Prescience : si c'est
            // l'adversaire, l'impact me touchera MOI (compteur joueur) ;
            // si c'est moi, l'impact touchera l'ADVERSAIRE (compteur adv).
            // Lancée au tour T, elle frappe à la fin du tour T+2. Le message
            // arrive juste avant "tour T+1" : 3 ici, 2 pendant T+1 (fin du
            // tour prochain), 1 pendant T+2 (fin de ce tour).
            if (estAdversaire) futureSightJoueurTours = 3; else futureSightAdversaireTours = 3;
            ObservationCollector.noterLanceurPrescience(estAdversaire);
            return;
        }
        if (cle.equals("cobblemon.battle.end.futuresight")) {
            String cible = MoveUseTracker.extraireProprietaire(contenu.getArgs().length > 0 ? contenu.getArgs()[0] : null);
            Boolean estAdversaire = ObservationCollector.determinerAttaquant(cible);
            if (estAdversaire == null) return;
            if (estAdversaire) futureSightAdversaireTours = 0; else futureSightJoueurTours = 0;
            ObservationCollector.oublierPrescience(estAdversaire);
            return;
        }

        // Terrains
        // Seulement fieldstart / fieldend. Avant, toute clé contenant le nom du
        // champ comptait : « heal.grassyterrain » (soin de fin de tour) le
        // relançait pour 5 tours à CHAQUE tour, « activate.mistyterrain » aussi,
        // et « fieldend.X » (qui ne finit pas par .end) le reposait au lieu de
        // l'enlever : le champ restait affiché longtemps après sa disparition.
        boolean debutChamp = cle.startsWith("cobblemon.battle.fieldstart.");
        boolean finChamp = cle.startsWith("cobblemon.battle.fieldend.");
        if ((debutChamp || finChamp) && (cle.contains("electricterrain") || cle.contains("grassyterrain")
                || cle.contains("psychicterrain") || cle.contains("mistyterrain"))) {
            boolean finTerrain = finChamp;
            if (cle.contains("electricterrain")) terrainActif = finTerrain ? Field.TypeTerrain.AUCUN : Field.TypeTerrain.ELECTRIQUE;
            else if (cle.contains("grassyterrain")) terrainActif = finTerrain ? Field.TypeTerrain.AUCUN : Field.TypeTerrain.HERBU;
            else if (cle.contains("psychicterrain")) terrainActif = finTerrain ? Field.TypeTerrain.AUCUN : Field.TypeTerrain.PSYCHIQUE;
            else terrainActif = finTerrain ? Field.TypeTerrain.AUCUN : Field.TypeTerrain.BRUMEUX;

            if (finTerrain) {
                toursTerrainRestants = 0;
                D_TERRAIN.arreter();
            } else {
                D_TERRAIN.demarrer(dureeTerrain(), poseParCoup);
                toursTerrainRestants = dureeTerrain();
                dureeTerrainInitiale = toursTerrainRestants;
                toursDepuisDebutTerrain = 0;
                Object[] argsTerrain = contenu.getArgs();
                capturerPoseurTerrain(argsTerrain.length > 0 ? argsTerrain[0] : null);
            }
        }
    }

    private static void majDuree(Duree d, boolean debut, int total, boolean parCoup) {
        if (debut) d.demarrer(total, parCoup);
        else d.arreter();
    }

    public static Field construireField() {
        Field f = new Field();
        f.setMeteo(meteoActive);
        f.setTerrain(terrainActif);
        f.getEcransJoueur().setProtection(reflectJoueur);
        f.getEcransJoueur().setMurLumiere(lightScreenJoueur);
        f.getEcransJoueur().setBrumeAurore(auroraVeilJoueur);
        f.getEcransAdversaire().setProtection(reflectAdversaire);
        f.getEcransAdversaire().setMurLumiere(lightScreenAdversaire);
        f.getEcransAdversaire().setBrumeAurore(auroraVeilAdversaire);
        return f;
    }

    public static boolean isDistorsion() {
        return distorsion;
    }

    public static boolean isStealthRockJoueur() { return stealthRockJoueur; }
    public static int getSpikesJoueur() { return spikesJoueur; }
    public static int getToxicSpikesJoueur() { return toxicSpikesJoueur; }
    public static boolean isStickyWebJoueur() { return stickyWebJoueur; }

    // Durées restantes (hypothèse basse : 5 tours, sans Roche Lisse/Lumargile)
    private static int toursMeteoRestants = 0;
    private static int toursEcransAdversaireRestants = 0;
    private static int toursEcransJoueurRestants = 0;

    private static boolean tailwindJoueur = false;
    private static boolean tailwindAdversaire = false;
    private static int toursTailwindJoueurRestants = 0;
    private static int toursTailwindAdversaireRestants = 0;

    public static boolean isTailwindJoueur() { return tailwindJoueur; }
    /** Tours de mon Vent Arrière, celui en cours compris (0 : pas actif). */
    public static int getToursTailwindJoueurRestants() { return toursTailwindJoueurRestants; }

    /** Protection=1, Mur Lumière=2, Voile Aurore=4 : pour savoir si mes écrans ont bougé pendant un tour. */
    public static int signatureEcransJoueur() {
        return (reflectJoueur ? 1 : 0) | (lightScreenJoueur ? 2 : 0) | (auroraVeilJoueur ? 4 : 0);
    }
    public static boolean isTailwindAdversaire() { return tailwindAdversaire; }

    public static int getToursMeteoRestants() { return toursMeteoRestants; }
    public static int getToursEcransAdversaireRestants() { return toursEcransAdversaireRestants; }
    public static int getToursEcransJoueurRestants() { return toursEcransJoueurRestants; }

    public static boolean adversaireAUnEcran() {
        return reflectAdversaire || lightScreenAdversaire || auroraVeilAdversaire;
    }

    public static boolean joueurAUnEcran() {
        return reflectJoueur || lightScreenJoueur || auroraVeilJoueur;
    }

    public static boolean adversaireAReflet() { return reflectAdversaire; }
    public static boolean adversaireAMurLumiere() { return lightScreenAdversaire; }
    public static boolean adversaireAVoileAurore() { return auroraVeilAdversaire; }
    public static boolean joueurAReflet() { return reflectJoueur; }
    public static boolean joueurAMurLumiere() { return lightScreenJoueur; }
    public static boolean joueurAVoileAurore() { return auroraVeilJoueur; }

    /** À appeler une fois par tour : décrémente les durées. */
    private static void capturerPoseurEcran() {
        correctionArgilePouvoirAppliquee = false;
        try {
            com.tropimon.tropicalc.calc.Pokemon adv = BattleStateTracker.getAdversaireActif();
            if (adv != null) poseurEcranAdversaire = adv.getEspece();
        } catch (Exception ignored) {
        }
    }

    /**
     * Le message fieldstart désigne le poseur (owned_pokemon(dresseur, espèce),
     * vu en log). L'ancienne version attribuait TOUJOURS le champ à
     * l'adversaire actif, y compris quand c'était mon Wimessir qui le posait.
     * Poseur inconnu ou dans mon camp : aucun Champ'Duit ne sera déduit.
     */
    private static void capturerPoseurTerrain(Object argPoseur) {
        correctionChampDuitAppliquee = false;
        poseurTerrainAdversaire = null;
        try {
            if (argPoseur == null) return;
            Boolean adverse = ObservationCollector.determinerAttaquant(
                MoveUseTracker.extraireProprietaire(argPoseur));
            if (!Boolean.TRUE.equals(adverse)) return;
            com.tropimon.tropicalc.calc.Pokemon adv = BattleStateTracker.getAdversaireActif();
            if (adv != null) poseurTerrainAdversaire = adv.getEspece();
        } catch (Exception ignored) {
        }
    }

    public static void nouveauTour() {
        D_TERRAIN.tour();
        D_DISTORSION.tour();
        D_VENT_JOUEUR.tour();
        D_VENT_ADV.tour();
        D_PROTECTION_JOUEUR.tour();
        D_PROTECTION_ADV.tour();
        D_MUR_JOUEUR.tour();
        D_MUR_ADV.tour();
        D_VOILE_JOUEUR.tour();
        D_VOILE_ADV.tour();
        if (toursMeteoRestants > 0) toursMeteoRestants--;
        if (futureSightJoueurTours > 0) futureSightJoueurTours--;
        if (futureSightAdversaireTours > 0) futureSightAdversaireTours--;
        if (toursEcransJoueurRestants > 0) toursEcransJoueurRestants--;
        if (toursTailwindJoueurRestants > 0 && --toursTailwindJoueurRestants == 0) tailwindJoueur = false;
        if (toursTailwindAdversaireRestants > 0 && --toursTailwindAdversaireRestants == 0) tailwindAdversaire = false;
        if (toursEcransAdversaireRestants > 0) {
            toursEcransAdversaireRestants--;
            // Le mur dure encore alors que notre hypothèse de départ (5
            // tours, pas d'Lumargile détecté au moment du lancement)
            // vient d'expirer : c'est la preuve comportementale que le
            // porteur a Lumargile depuis le début. Corrige la durée
            // restante vers 8 tours totaux, et confirme l'objet plutôt que
            // de continuer à afficher '?' - certain, pas juste probable.
            // Ne se déclenche qu'une fois par écran (flag remis à zéro au
            // sidestart suivant) pour ne pas se redéclencher à tort si la
            // durée initiale était déjà 8.
            if (toursEcransAdversaireRestants == 0 && adversaireAUnEcran() && !correctionArgilePouvoirAppliquee) {
                toursEcransAdversaireRestants = 3;   // 8 tours totaux - 5 déjà écoulés
                ObservationCollector.confirmerObjetDirect(poseurEcranAdversaire, "Lumargile");
                correctionArgilePouvoirAppliquee = true;
            }
        }
        if (terrainActif != Field.TypeTerrain.AUCUN) {
            toursDepuisDebutTerrain++;
            // Jamais 0 tant que le champ est actif : la fin réelle arrive par
            // le message fieldend, pas par ce compte.
            if (toursTerrainRestants > 1) toursTerrainRestants--;

            // Champ'Duit : preuve seulement quand le champ survit à un 6e
            // message de tour. Les logs montrent qu'un champ normal posé entre
            // deux tours (talent à l'entrée) voit passer 5 messages de tour
            // avant sa fin : l'ancien compte (5, -1 par message, conclusion à 0)
            // concluait donc au Champ'Duit sur TOUS les champs normaux.
            // Filet de sécurité : aucun champ ne dure plus de 8 tours (Champ'Duit)
            if (toursDepuisDebutTerrain > 9) {
                terrainActif = Field.TypeTerrain.AUCUN;
                toursTerrainRestants = 0;
                return;
            }
            if (toursDepuisDebutTerrain >= 6 && dureeTerrainInitiale < 8 && !correctionChampDuitAppliquee) {
                correctionChampDuitAppliquee = true;
                toursTerrainRestants = Math.max(1, 8 - toursDepuisDebutTerrain);
                ObservationCollector.confirmerObjetDirect(poseurTerrainAdversaire, "Champ'Duit");
            }
        }
    }

    public static void reinitialiser() {
        for (Duree d : new Duree[]{D_METEO, D_TERRAIN, D_DISTORSION, D_VENT_JOUEUR, D_VENT_ADV,
                D_PROTECTION_JOUEUR, D_PROTECTION_ADV, D_MUR_JOUEUR, D_MUR_ADV, D_VOILE_JOUEUR, D_VOILE_ADV}) {
            d.arreter();
        }
        dernierMessageCoup = false;
        meteoActive = Field.Meteo.AUCUNE;
        terrainActif = Field.TypeTerrain.AUCUN;
        distorsion = false;
        reflectJoueur = false;
        lightScreenJoueur = false;
        auroraVeilJoueur = false;
        reflectAdversaire = false;
        lightScreenAdversaire = false;
        auroraVeilAdversaire = false;
        stealthRockJoueur = false;
        stealthRockAdversaire = false;
        spikesJoueur = 0;
        spikesAdversaire = 0;
        toxicSpikesJoueur = 0;
        toxicSpikesAdversaire = 0;
        stickyWebJoueur = false;
        stickyWebAdversaire = false;
        toursMeteoRestants = 0;
        toursEcransAdversaireRestants = 0;
        toursEcransJoueurRestants = 0;
        tailwindJoueur = false;
        tailwindAdversaire = false;
        toursTailwindJoueurRestants = 0;
        toursTailwindAdversaireRestants = 0;
        substituteJoueur = false;
        substituteAdversaire = false;
        relaisJoueur = false;
        relaisAdversaire = false;
        futureSightJoueurTours = 0;
        futureSightAdversaireTours = 0;
        poseurEcranAdversaire = null;
        correctionArgilePouvoirAppliquee = false;
        toursTerrainRestants = 0;
        poseurTerrainAdversaire = null;
        correctionChampDuitAppliquee = false;
        toursDepuisDebutTerrain = 0;
        dureeTerrainInitiale = 5;
    }

    /**
     * Change-Côté (Court Change), capacité signature de Pyrobut (nom vérifié
     * avant implémentation) : échange TOUS les effets de terrain entre les
     * deux côtés - murs, pièges d'entrée. Confirmé sur Bulbapedia/Poképédia.
     * Signalé par l'utilisateur : sans cette fonction, un joueur qui change
     * de côté puis de Pokémon se voyait annoncer des dégâts de pièges qui
     * avaient en réalité déjà basculé chez l'adversaire.
     *
     * Vent Arrière est échangé aussi (suivi par camp avec sa durée restante).
     * Brume n'est jamais suivie, usage très rare en compétitif - limite assumée.
     */
    // Change-Côté : l'échange attend le message suivant, qui peut être un échec
    // (« fail » : rien à échanger, log du 25/10)
    private static boolean echangeEnAttente = false;

    public static void echangerCotesSiReussi() {
        echangeEnAttente = true;
    }

    public static void echangerCotes() {
        boolean tmpB;
        tmpB = reflectJoueur; reflectJoueur = reflectAdversaire; reflectAdversaire = tmpB;
        tmpB = lightScreenJoueur; lightScreenJoueur = lightScreenAdversaire; lightScreenAdversaire = tmpB;
        tmpB = auroraVeilJoueur; auroraVeilJoueur = auroraVeilAdversaire; auroraVeilAdversaire = tmpB;
        int tmpI;
        tmpI = toursEcransJoueurRestants; toursEcransJoueurRestants = toursEcransAdversaireRestants; toursEcransAdversaireRestants = tmpI;
        tmpB = stealthRockJoueur; stealthRockJoueur = stealthRockAdversaire; stealthRockAdversaire = tmpB;
        tmpI = spikesJoueur; spikesJoueur = spikesAdversaire; spikesAdversaire = tmpI;
        tmpI = toxicSpikesJoueur; toxicSpikesJoueur = toxicSpikesAdversaire; toxicSpikesAdversaire = tmpI;
        tmpB = stickyWebJoueur; stickyWebJoueur = stickyWebAdversaire; stickyWebAdversaire = tmpB;
        tmpB = tailwindJoueur; tailwindJoueur = tailwindAdversaire; tailwindAdversaire = tmpB;
        tmpI = toursTailwindJoueurRestants; toursTailwindJoueurRestants = toursTailwindAdversaireRestants; toursTailwindAdversaireRestants = tmpI;
        // Le "poseur présumé" ne correspond plus au bon écran après
        // l'échange - mieux vaut arrêter d'en déduire Lumargile que de
        // continuer avec une attribution devenue fausse.
        poseurEcranAdversaire = null;
        echanger(D_VENT_JOUEUR, D_VENT_ADV);
        echanger(D_PROTECTION_JOUEUR, D_PROTECTION_ADV);
        echanger(D_MUR_JOUEUR, D_MUR_ADV);
        echanger(D_VOILE_JOUEUR, D_VOILE_ADV);
    }

    private static void echanger(Duree a, Duree b) {
        Duree t = new Duree();
        t.copierDe(a);
        a.copierDe(b);
        b.copierDe(t);
    }
}
