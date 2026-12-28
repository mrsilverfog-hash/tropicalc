package com.tropimon.tropicalc.client;

import com.cobblemon.mod.common.api.moves.Move;
import com.cobblemon.mod.common.api.moves.MoveTemplate;
import com.cobblemon.mod.common.api.moves.Moves;
import com.tropimon.tropicalc.battle.BattleStateTracker;
import com.tropimon.tropicalc.battle.BoostTracker;
import com.tropimon.tropicalc.battle.FieldTracker;
import com.tropimon.tropicalc.battle.ObservationCollector;
import com.tropimon.tropicalc.battle.TypeTracker;
import com.tropimon.tropicalc.calc.DamageCalculator;
import com.tropimon.tropicalc.calc.Field;
import com.tropimon.tropicalc.calc.Pokemon;
import com.tropimon.tropicalc.calc.PokemonType;
import com.tropimon.tropicalc.calc.ResidualProjector;
import com.tropimon.tropicalc.calc.ShowdownIdMapper;
import com.tropimon.tropicalc.calc.SmogonDataLoader;
import com.tropimon.tropicalc.calc.Stat;
import com.tropimon.tropicalc.calc.StatHypothesis;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

public final class CalcOverlay implements HudRenderCallback {

    private static final int COULEUR_TEXTE = 0xFFFFFF;
    private static final int COULEUR_KO = 0xFF5555;
    private static final int COULEUR_MOUCHOIR = 0xFF5599FF;   // bleu : hypothèse Mouchoir Choix
    private static final int COULEUR_TITRE = 0xFFD700;
    private static final int COULEUR_DANGER = 0xFF8800;
    private static final int COULEUR_REVELE = 0x55FF55;
    private static final int COULEUR_GRIS = 0xAAAAAA;
    private static final int COULEUR_CLONE = 0xFFD8A8FF;   // violet clair : effet du Clone

    private record LigneTexte(String texte, int x, int y, int couleur) {}
    private record LigneIcone(int type, int x, int y) {}   // voir TEXTURES_ICONES pour la liste des types
    private record LigneRect(int x, int y, int w, int h, int couleur) {}
    private record LigneTexture(net.minecraft.util.Identifier id, int x, int y, int taille) {}

    private final List<LigneTexte> lignesAffichage = new ArrayList<>();
    private final List<LigneIcone> iconesAffichage = new ArrayList<>();
    private final List<LigneRect> rectsAffichage = new ArrayList<>();
    private final List<LigneTexture> texturesAffichage = new ArrayList<>();

    /** "dort encore 2 tours, agit au tour 15" / "se réveille et agit ce tour (tour 15)". */
    private static String texteRepos(int tours) {
        int tour = ObservationCollector.getNumeroTour();
        if (tours == 1) return "se réveille et agit ce tour" + (tour > 0 ? " (tour " + tour + ")" : "");
        int dort = tours - 1;
        return "dort encore " + dort + " tour" + (dort > 1 ? "s" : "")
            + (tour > 0 ? ", agit au tour " + (tour + tours - 1) : ", agit dans " + tours + " tours");
    }

    /** Bufférise une ligne de texte au lieu de la dessiner immédiatement : permet de
     *  connaître la taille réelle du contenu AVANT de dessiner le cadre qui l'entoure. */
    private void dessinerTexte(String texte, int x, int y, int couleur) {
        lignesAffichage.add(new LigneTexte(texte, x, y, couleur));
    }

    /** Construit "Atq+2, Vit-1" à partir des stages actifs (hors PV), vide si tous neutres. */
    private String formatBoosts(Pokemon p) {
        String[][] abrev = {
            {"ATTAQUE", "Atq"}, {"DEFENSE", "Def"}, {"ATTAQUE_SPE", "AtqSpé"},
            {"DEFENSE_SPE", "DéfSpé"}, {"VITESSE", "Vit"}
        };
        StringBuilder sb = new StringBuilder();
        for (Stat s : Stat.values()) {
            if (s == Stat.PV) continue;
            int stage = p.getStage(s);
            if (stage == 0) continue;
            String court = s.name();
            for (String[] a : abrev) if (a[0].equals(court)) court = a[1];
            if (sb.length() > 0) sb.append(", ");
            sb.append(court).append(stage > 0 ? "+" : "").append(stage);
        }
        return sb.toString();
    }

    @Override
    public void onHudRender(DrawContext context, net.minecraft.client.render.RenderTickCounter tickCounter) {
        // Doit tourner AUSSI hors combat : c'est là que le reset entre combats s'exécute
        ObservationCollector.tick();

        if (!com.tropimon.tropicalc.ModToggle.estActif()) return;
        if (!BattleStateTracker.estEnCombat()) return;
        // Mauvais mod pour ce format : un avertissement au lieu de calculs faux
        if (Boolean.TRUE.equals(BattleStateTracker.estFormatRandom())) {
            context.drawTextWithShadow(net.minecraft.client.MinecraftClient.getInstance().textRenderer,
                net.minecraft.text.Text.literal("TropiCalc : combat random détecté, active RandomPvp"), 4, 4, 0xFFFFAA55);
            return;
        }
        if (ObservationCollector.estCombatSauvage()) return;
        // Combat double : c'est DoubleOverlay qui affiche (touche 2 du pavé)
        if (BattleStateTracker.estCombatDouble()) return;

        Pokemon adversaireBase = BattleStateTracker.getAdversaireActif();
        com.cobblemon.mod.common.pokemon.Pokemon monComplet = BattleStateTracker.getPokemonCompletJoueurAffichage();
        Pokemon joueur = BattleStateTracker.getJoueurActifDepuisEquipe();
        if (joueur == null) joueur = BattleStateTracker.getJoueurActif();

        if (adversaireBase == null || joueur == null || monComplet == null) return;

        // Sécurité pour l'objet réel du joueur (Ballon détruit, Sabotage
        // subi, vol via Pickpocket) : voir ObservationCollector pour le détail.
        ObservationCollector.appliquerObjetReelJoueur(joueur);

        lignesAffichage.clear();
        iconesAffichage.clear();
        rectsAffichage.clear();
        texturesAffichage.clear();

        joueur.setCoupsRageFistSubis(ObservationCollector.getCoupsRageFistJoueur(joueur.getEspece()));

        // Espèce stable pour la détection de switch : celle de l'équipe (ex: "Métamorph"),
        // PAS l'espèce copiée si transformé — sinon chaque transformation/changement de
        // cible copiée déclenche à tort une purge des boosts comme un vrai switch.
        String especeJoueurStable = joueur.getEspece();

        // (copie exacte de mon Pokémon si c'est un Métamorph adverse transformé)
        Pokemon adversaire = ObservationCollector.adversaireAffiche(adversaireBase);

        // Morphing / Imposteur : stats, types et talent de la CIBLE copiée
        // (gardée même si l'adversaire a changé de Pokémon depuis), PV,
        // objet et statut de Métamorph.
        boolean transforme = ObservationCollector.isJoueurTransforme();
        Pokemon cibleMorphing = null;
        if (transforme) {
            cibleMorphing = ObservationCollector.getCibleMorphingJoueur();
            if (cibleMorphing == null) cibleMorphing = adversaireBase;
            joueur = ObservationCollector.construireMorphing(joueur, cibleMorphing);
            // PV réels lus dans le combat : l'équipe ne suit plus pendant la transformation
            int pvReels = BattleStateTracker.getPvBrutJoueurActif();
            if (pvReels >= 0) joueur.setPvActuels(Math.min(pvReels, joueur.getPvMax()));
        }

        // Mes capacités : celles de ma fiche, ou celles copiées par Morphing
        // (menu d'attaque du jeu ; à défaut, capacités connues de la cible et
        // Smogon, marquées "?")
        List<CapaciteAffichee> mesCapacites = new ArrayList<>();
        if (transforme) {
            List<String> ids = ObservationCollector.getCapacitesMorphing();
            boolean incertain = ids.isEmpty();
            if (incertain) ids = capacitesProbables(cibleMorphing.getEspece());
            for (String id : ids) {
                MoveTemplate t = Moves.INSTANCE.getByName(id);
                if (t == null) continue;
                mesCapacites.add(new CapaciteAffichee(t.getDisplayName().getString() + (incertain ? " ?" : ""),
                    convertirTemplate(t)));
            }
        } else {
            for (Move coup : monComplet.getMoveSet()) {
                if (coup != null) mesCapacites.add(new CapaciteAffichee(coup.getDisplayName().getString(), convertirCapacite(coup)));
            }
        }

        // Purge les stages si le Pokémon actif d'un camp a changé (switch)
        BoostTracker.verifierActifs(especeJoueurStable, adversaireBase.getEspece());

        // Boosts live des deux camps
        for (Stat s : Stat.values()) {
            if (s != Stat.PV) {
                int stageAdv = BoostTracker.getStageAdversaire(s);
                if (stageAdv != 0) adversaire.setStage(s, stageAdv);
                int stageJoueur = BoostTracker.getStageJoueur(s);
                if (stageJoueur != 0) joueur.setStage(s, stageJoueur);
            }
        }

        // Types modifiés en combat (Détrempage, Protéen, Libéro)
        TypeTracker.appliquer(joueur, adversaire);

        MinecraftClient client = MinecraftClient.getInstance();
        int x = 8;
        int hauteurLigne = client.textRenderer.fontHeight + 2;

        // Le panneau a beaucoup grandi (Résiduel, Verrou Choix, durées, jusqu'à
        // 6 capacités adverses...) : estimation haute du nombre de lignes pour
        // garantir qu'il reste visible même sur petite résolution / GUI Scale élevée.
        int nbCapacitesJoueur = mesCapacites.size();
        int lignesEstimees = 2 + nbCapacitesJoueur + 1 + 6 + 1 + 2 + 1 + 2 + 3;
        int hauteurEstimee = lignesEstimees * hauteurLigne + 12;
        int scaledHeight = client.getWindow().getScaledHeight();
        int y = Math.min(170, Math.max(4, scaledHeight - hauteurEstimee));

        // Position de départ du cadre : le fond et la bordure sont dessinés à la
        // TOUTE FIN de la fonction, une fois la taille réelle du contenu connue
        // (tout le texte/icônes est bufferisé au lieu d'être dessiné immédiatement).
        int yDebutCadre = y - 4;
        int xDebutCadre = x - 4;

        Field field = FieldTracker.construireField();

        // Prescience : dégâts à l'impact (lanceur gardé au lancement)
        prescienceSurAdv = null;
        prescienceSurMoi = null;
        try {
            com.tropimon.tropicalc.calc.Move fs = convertirTemplate(Moves.INSTANCE.getByName("futuresight"));
            if (fs != null && FieldTracker.getFutureSightAdversaireTours() > 0) {
                Pokemon lanceur = ObservationCollector.getLanceurPrescienceJoueur();
                if (lanceur != null) {
                    // Boosts seulement s'il est toujours sur le terrain
                    if (lanceur.getEspece().equalsIgnoreCase(joueur.getEspece())) {
                        for (Stat st : Stat.values()) if (st != Stat.PV) lanceur.setStage(st, BoostTracker.getStageJoueur(st));
                    } else {
                        for (Stat st : Stat.values()) if (st != Stat.PV) lanceur.setStage(st, 0);
                    }
                    prescienceSurAdv = DamageCalculator.calculer(lanceur, adversaire, fs, field, field.getEcransAdversaire(), false);
                    prescienceSurAdvKO = texteKO(prescienceSurAdv, lanceur, adversaire, fs, field, true);
                }
            }
            if (fs != null && FieldTracker.getFutureSightJoueurTours() > 0) {
                Pokemon lanceur = ObservationCollector.getLanceurPrescienceAdversaire();
                if (lanceur != null) {
                    boolean toujoursLa = lanceur.getEspece().equalsIgnoreCase(adversaireBase.getEspece());
                    for (Stat st : Stat.values()) {
                        if (st != Stat.PV) lanceur.setStage(st, toujoursLa ? BoostTracker.getStageAdversaire(st) : 0);
                    }
                    prescienceSurMoi = DamageCalculator.calculer(lanceur, joueur, fs, field, field.getEcransJoueur(), false);
                    prescienceSurMoiKO = texteKO(prescienceSurMoi, lanceur, joueur, fs, field, false);
                }
            }
        } catch (Exception ignored) {
        }

        // --- Section 1 : mes capacités ---
        String titre = transforme
            ? "TropiCalc [transformé en " + nomEspece(cibleMorphing.getEspece()) + "]" : "TropiCalc";
        dessinerTexte(titre, x, y, COULEUR_TITRE);
        y += hauteurLigne + 2;


        // Boosts actifs des deux camps, pour vérifier visuellement que le
        // mod utilise bien le même stage que ce qui est réellement en jeu.
        String boostsJoueur = formatBoosts(joueur);
        String boostsAdv = formatBoosts(adversaire);
        if (!boostsJoueur.isEmpty() || !boostsAdv.isEmpty()) {
            String ligneBoosts = (boostsJoueur.isEmpty() ? "" : "Toi : " + boostsJoueur)
                + (!boostsJoueur.isEmpty() && !boostsAdv.isEmpty() ? "  |  " : "")
                + (boostsAdv.isEmpty() ? "" : "Adv : " + boostsAdv);
            dessinerTexte(ligneBoosts, x, y, COULEUR_MOUCHOIR);
            y += hauteurLigne;
        }

        // --- Prescience : en haut, juste sous le titre, pour ne pas la rater ---
        // Quand elle frappe et combien, une ligne par camp.
        if (FieldTracker.getFutureSightJoueurTours() > 0) {
            dessinerIcone(6, x, y);
            dessinerTexte("Prescience sur toi, " + quandPrescience(FieldTracker.getFutureSightJoueurTours())
                + texteDegatsPrescience(prescienceSurMoi), x + 13, y,
                prescienceSurMoi != null && prescienceSurMoi.koGaranti ? COULEUR_KO : COULEUR_DANGER);
            y += hauteurLigne;
        }
        if (FieldTracker.getFutureSightAdversaireTours() > 0) {
            dessinerIcone(6, x, y);
            dessinerTexte("Prescience sur adv, " + quandPrescience(FieldTracker.getFutureSightAdversaireTours())
                + texteDegatsPrescience(prescienceSurAdv), x + 13, y, COULEUR_REVELE);
            y += hauteurLigne;
        }

        // Compteur de Repos : quand mon Pokémon se réveille exactement.
        int toursRepos = ObservationCollector.getToursAvantReveilRepos(joueur.getEspece());
        if (toursRepos < 0) {
            // Le compteur est indexé par l'espèce lue côté combat : repli au cas où
            // la lecture depuis l'équipe l'écrirait autrement (forme régionale...).
            Pokemon actifCombat = BattleStateTracker.getJoueurActif();
            if (actifCombat != null) toursRepos = ObservationCollector.getToursAvantReveilRepos(actifCombat.getEspece());
        }
        if (toursRepos > 0) {
            dessinerTexte("Repos : " + texteRepos(toursRepos), x, y, toursRepos == 1 ? COULEUR_REVELE : COULEUR_DANGER);
            y += hauteurLigne;
        }
        // Même compteur pour l'adversaire. Couleurs inversées : son réveil est
        // une menace pour moi.
        int toursReposAdv = ObservationCollector.getToursAvantReveilReposAdversaire(adversaireBase.getEspece());
        if (toursReposAdv > 0) {
            String matinal = ObservationCollector.isReposAdversaireMatinalPossible(adversaireBase.getEspece())
                && toursReposAdv > 1 ? " (un tour plus tôt si Matinal)" : "";
            dessinerTexte("Repos adv. : " + texteRepos(toursReposAdv) + matinal, x, y,
                toursReposAdv == 1 ? COULEUR_KO : COULEUR_REVELE);
            y += hauteurLigne;
        }

        // Vitesses effectives (Distorsion inverse la priorité)
        int vitJoueur = vitesseEffective(joueur, true);
        int vitAdversaire = Math.max(vitesseEffective(adversaire, false),
            ObservationCollector.getVitesseMinObservee(adversaireBase.getEspece()));
        // Symétrique : si le joueur a déjà prouvé être plus rapide dans ce
        // combat (mêmes garde-fous que pour le plancher ci-dessus), ça
        // plafonne aussi l'estimation - une estimation Smogon par défaut
        // peut sinon rester trop haute même après une preuve claire du
        // contraire observée en combat.
        vitAdversaire = Math.min(vitAdversaire,
            ObservationCollector.getVitesseMaxObservee(adversaireBase.getEspece()));
        boolean distorsion = FieldTracker.isDistorsion();
        // Métamorph transformé : il copie la Vitesse RÉELLE de sa cible, dont
        // les EV et la nature sont inconnus. La valeur affichée vient du set
        // Smogon estimé de la cible ; la plage va de 0 EV nature - à 252 EV
        // nature +, resserrée par ce qu'on a vu de la cible dans le combat.
        // Mouchoir, boosts, statut et Vent Arrière appliqués à toute la plage.
        String plageMorphing = "";
        boolean morphingIncertain = false;
        if (transforme && cibleMorphing != null) {
            int statEstimee = joueur.getStatCalculee(Stat.VITESSE);
            if (statEstimee > 0) {
                double rapport = (double) vitJoueur / statEstimee;
                int min = Integer.MAX_VALUE, max = 0;
                for (com.tropimon.tropicalc.calc.SetInferenceEngine.NatureBoost n
                        : com.tropimon.tropicalc.calc.SetInferenceEngine.NatureBoost.values()) {
                    for (int ev : new int[]{0, 252}) {
                        int v = com.tropimon.tropicalc.calc.SetInferenceEngine.construirePokemonHypothetique(
                            joueur, Stat.VITESSE, ev, n, StatHypothesis.AUCUN, StatHypothesis.AUCUN)
                            .getStatCalculee(Stat.VITESSE);
                        min = Math.min(min, v);
                        max = Math.max(max, v);
                    }
                }
                String especeCible = cibleMorphing.getEspece();
                int obsMin = ObservationCollector.getVitesseMinObservee(especeCible);
                int obsMax = ObservationCollector.getVitesseMaxObservee(especeCible);
                if (obsMin > min) min = Math.min(obsMin, max);
                if (obsMax < max) max = Math.max(obsMax, min);
                int stat = Math.max(min, Math.min(max, statEstimee));
                vitJoueur = (int) Math.floor(stat * rapport);
                int effMin = (int) Math.floor(min * rapport);
                int effMax = (int) Math.floor(max * rapport);
                if (effMin != effMax) {
                    plageMorphing = " [" + effMin + "-" + effMax + "]";
                    boolean minPremier = distorsion ? effMin < vitAdversaire : effMin > vitAdversaire;
                    boolean maxPremier = distorsion ? effMax < vitAdversaire : effMax > vitAdversaire;
                    morphingIncertain = minPremier != maxPremier;
                }
            }
        }
        boolean joueurPremier = distorsion ? vitJoueur < vitAdversaire : vitJoueur > vitAdversaire;
        boolean egalite = vitJoueur == vitAdversaire;
        String fleche = morphingIncertain ? "?" : egalite ? "=" : (joueurPremier ? ">" : "<");
        int couleurVitesse = morphingIncertain || egalite ? COULEUR_TEXTE : (joueurPremier ? COULEUR_REVELE : COULEUR_KO);
        String suffixe = "";   // Distorsion : pastille dans le bloc Terrain
        String texteVitesse = String.format("Vitesse : %d%s%s %s %d%s", vitJoueur, texteTurbo(joueur), plageMorphing, fleche, vitAdversaire, suffixe);
        dessinerTexte(texteVitesse, x, y, couleurVitesse);

        // Hypothèse Mouchoir Choix : sa vitesse x1.5 s'il en tenait un.
        // Affiché en bleu entre parenthèses tant que ce n'est pas déjà son objet
        // connu, pour anticiper le pire cas de priorité.
        String objetAdversaire = adversaire.getObjet();
        boolean mouchoirDejaPris = "Mouchoir Choix".equals(objetAdversaire);
        int largeurVitesse = client.textRenderer.getWidth(texteVitesse);
        // Choix exclu (deux capacités sans sortir) : pas de Mouchoir possible
        if (!mouchoirDejaPris && !ObservationCollector.estChoixExclu(adversaireBase.getEspece())) {
            // Sa vitesse maximale SANS objet (252 EV, nature +Vitesse, meilleur
            // talent, état actuel) : si tu es au-dessus et qu'il te dépasse sans
            // priorité, c'est forcément un Mouchoir.
            int vitMax = ObservationCollector.vitesseMaxSansObjetActuelle(adversaireBase);
            if (vitMax > 0) {
                String texteMax = " max " + vitMax;
                dessinerTexte(texteMax, x + largeurVitesse, y, COULEUR_GRIS);
                largeurVitesse += client.textRenderer.getWidth(texteMax);
            }
            int vitMouchoir = (int) Math.floor(vitAdversaire * 1.5);
            String texteMouchoir = String.format(" (%d)", vitMouchoir);
            dessinerTexte(texteMouchoir, x + largeurVitesse, y, COULEUR_MOUCHOIR);
        }
        y += hauteurLigne;

        // --- Terrain / Toi / Adv : pastilles colorées, tours restants en carrés ---
        // Juste sous la vitesse : pièges, écrans et météo sont à voir avant de
        // choisir (Pics Toxik pas vus avant d'envoyer Mamanbo, 25/10).
        BlocTerrain blocTerrain = BlocTerrain.construire(client.textRenderer, field, joueur, adversaire,
            x, y + 1, Math.min(290, client.getWindow().getScaledWidth() - x - 12));
        if (blocTerrain.hauteur > 0) {
            for (BlocTerrain.Rect rr : blocTerrain.rects) rectsAffichage.add(new LigneRect(rr.x(), rr.y(), rr.w(), rr.h(), rr.couleur()));
            for (BlocTerrain.Icone ic : blocTerrain.icones) texturesAffichage.add(new LigneTexture(ic.id(), ic.x(), ic.y(), 9));
            for (BlocTerrain.Texte tx : blocTerrain.textes) dessinerTexte(tx.texte(), tx.x(), tx.y(), tx.couleur());
            y += blocTerrain.hauteur + 3;
        }

        // Recul par contact : Casque Brut (~17%) + Épine de Fer / Peau Dure (12.5%)
        boolean objetAdvSur = ObservationCollector.estObjetConfirme(adversaireBase.getEspece());
        String talentAdv = adversaire.getTalent();
        boolean epines = "Épine de Fer".equals(talentAdv) || "Pic Acier".equals(talentAdv)
            || "Peau Dure".equals(talentAdv)
            || ObservationCollector.aChipTalentConfirme(adversaireBase.getEspece());
        boolean casqueBrut = "Casque Brut".equals(adversaire.getObjet());

        for (CapaciteAffichee ca : mesCapacites) {
            com.tropimon.tropicalc.calc.Move capacite = ca.capacite();
            if (capacite == null) continue;
            boolean cloneEnFace = FieldTracker.adversaireAUnClone();
            if (capacite.estCapaciteDeStatut()) {
                // Statut visant l'adversaire : échoue contre son Clone
                if (cloneEnFace && statutBloqueParClone(joueur, capacite.getNom())) {
                    dessinerTexte(ca.nom(), x, y, COULEUR_GRIS);
                    dessinerTexte(" (échoue : clone)", x + client.textRenderer.getWidth(ca.nom()), y, COULEUR_CLONE);
                    y += hauteurLigne;
                }
                continue;
            }

            // Fulgurayon : +1 Attaque Spéciale GARANTI dès son lancement -
            // même traitement que côté adversaire, appliqué directement au
            // calcul plutôt que d'afficher deux scénarios (pas conditionnel).
            boolean estFulgurayon = "electroshot".equals(capacite.getNom());
            if (estFulgurayon) joueur.modifierStage(Stat.ATTAQUE_SPE, 1);

            // Immunité Sol via Ballon : si l'objet n'est qu'ESTIMÉ (pas
            // confirmé), "immunisé" serait un mensonge présenté comme une
            // certitude - une mauvaise estimation de pourcentage de dégâts
            // est gênante, une fausse immunité fait perdre un tour entier.
            // On calcule donc sans le Ballon tant qu'il n'est pas confirmé,
            // et on signale le risque réel au lieu de l'ignorer.
            boolean ballonEstimeNonConfirme = capacite.getType() == com.tropimon.tropicalc.calc.PokemonType.SOL
                && "Ballon".equals(adversaire.getObjet()) && !objetAdvSur;
            if (ballonEstimeNonConfirme) adversaire.setObjet(null);

            DamageCalculator.Resultat r;
            try {
                r = DamageCalculator.calculer(joueur, adversaire, capacite, field, field.getEcransAdversaire(), false);
            } finally {
                if (estFulgurayon) joueur.modifierStage(Stat.ATTAQUE_SPE, -1);
                if (ballonEstimeNonConfirme) adversaire.setObjet("Ballon");
            }
            String nom = ca.nom();
            String ligne;
            int couleur = COULEUR_TEXTE;
            String texteReste = null;
            int couleurReste = COULEUR_REVELE;
            String texteCloneMoi = cloneEnFace ? texteClone(joueur, adversaire, capacite, r, false) : null;
            if (r.immunise) {
                ligne = nom + " : immunisé";
            } else {
                String nomCap = capacite.getNom();
                boolean frappePhysiqueDef = capacite.getCategorie() == com.tropimon.tropicalc.calc.Move.Categorie.PHYSIQUE
                    || "psyshock".equals(nomCap) || "psystrike".equals(nomCap) || "secretsword".equals(nomCap);
                Stat statDef = frappePhysiqueDef ? Stat.DEFENSE : Stat.DEFENSE_SPE;
                String marqueur = adversaire.estCorrigee(statDef) ? "~" : "";
                String suffixeBoost = estFulgurayon ? " (+1)" : "";
                String suffixeBallon = ballonEstimeNonConfirme ? " (0% si Ballon)" : "";
                ligne = String.format("%s : %s%.0f%% - %.0f%%%s%s%s", nom, marqueur, r.pourcentageMin, r.pourcentageMax,
                    suffixeBoost, suffixeBallon, texteKO(r, joueur, adversaire, capacite, field, true));
                if (FieldTracker.getFutureSightAdversaireTours() == 1) {
                    ligne += texteKOAvecPrescience(r, prescienceSurAdv, adversaire.getPvActuels());
                }


                // Laser Hasard : 30% de chances de doubler sa puissance (80 -> 160).
                // Valeur normale, puis entre parenthèses la valeur si ça double.
                if ("ficklebeam".equals(nomCap)) {
                    DamageCalculator.Resultat boostee = calculerAvecPuissanceForcee(
                        joueur, adversaire, capacite, 160, field, field.getEcransAdversaire());
                    ligne = String.format("%s : %s%.0f%% - %.0f%% (%.0f%% - %.0f%%)", nom, marqueur,
                        r.pourcentageMin, r.pourcentageMax,
                        boostee.pourcentageMin, boostee.pourcentageMax);
                }

                // Prise de Bec / Branchicrok : double puissance si J'agis
                // avant l'adversaire. Affiche les DEUX scénarios plutôt que
                // de deviner l'ordre d'action.
                if ("boltbeak".equals(nomCap) || "fishiousrend".equals(nomCap)) {
                    DamageCalculator.Resultat avant = calculerAvecPuissanceForcee(
                        joueur, adversaire, capacite, 170, field, field.getEcransAdversaire());
                    DamageCalculator.Resultat apres = calculerAvecPuissanceForcee(
                        joueur, adversaire, capacite, 85, field, field.getEcransAdversaire());
                    ligne = String.format("%s (avt) : %.0f%%-%.0f%% | (après) : %.0f%%-%.0f%%", nom,
                        avant.pourcentageMin, avant.pourcentageMax,
                        apres.pourcentageMin, apres.pourcentageMax);
                }
                if ((casqueBrut || epines)
                        && com.tropimon.tropicalc.calc.ContactMoves.estContact(capacite.getNom())) {
                    int coups = DamageCalculator.nombreDeCoupsMax(capacite, joueur);
                    double recul = ((epines ? 100.0 / 8 : 0) + (casqueBrut ? 100.0 / 6 : 0)) * coups;
                    ligne += String.format(" | -%.0f%% toi%s", recul,
                        casqueBrut && !objetAdvSur ? "?" : "");
                }
                if (r.koGaranti) couleur = COULEUR_KO;
                else if (r.koPossible) couleur = 0xFFAA00;
                int[] reste = pvApresReculEtOrbe(joueur, adversaire, capacite, r);
                if (reste != null) {
                    double pvMax = Math.max(1, joueur.getPvMax());
                    long bas = Math.round(100.0 * reste[0] / pvMax);
                    long haut = Math.round(100.0 * reste[1] / pvMax);
                    texteReste = reste[1] <= 0 ? " (R = K.O.)"
                        : bas == haut ? String.format(" (R = %d%%)", haut)
                        : String.format(" (R = %d-%d%%)", bas, haut);
                    if (reste[0] <= 0) couleurReste = COULEUR_KO;
                }
            }
            dessinerTexte(ligne, x, y, couleur);
            int xSuite = x + client.textRenderer.getWidth(ligne);
            if (texteReste != null) {
                dessinerTexte(texteReste, xSuite, y, couleurReste);
                xSuite += client.textRenderer.getWidth(texteReste);
            }
            if (texteCloneMoi != null) dessinerTexte(texteCloneMoi, xSuite, y, COULEUR_CLONE);
            y += hauteurLigne;
        }

        // --- Section 2 : capacités adverses (révélées + top Smogon) ---
        String especeAdv = ObservationCollector.getEspaceAdversaireCourant();
        if (especeAdv == null) especeAdv = adversaireBase.getEspece();

        SmogonDataLoader.SmogonPokemonData smogon = SmogonDataLoader.getDonnees(especeAdv);
        List<MoveTemplate> coupsReveles = ObservationCollector.getCoupsAdversaireReveles(especeAdv);
        // Métamorph adverse transformé en mon Pokémon : il a MES capacités,
        // connues avec certitude.
        List<String> copiees = ObservationCollector.getCapacitesMorphingAdversaire();
        if (!copiees.isEmpty()) {
            coupsReveles = new ArrayList<>();
            for (String id : copiees) {
                MoveTemplate t = Moves.INSTANCE.getByName(id);
                if (t != null) coupsReveles.add(t);
            }
            smogon = null;
        }

        LinkedHashSet<String> reveleIds = new LinkedHashSet<>();
        for (MoveTemplate t : coupsReveles) reveleIds.add(t.getName());

        List<MoveTemplate> aAfficher = new ArrayList<>(coupsReveles);
        // Jeu complet (4 attaques vues, ou copié par mon Métamorph) : rien à supposer
        if (smogon != null && reveleIds.size() < 4 && !ObservationCollector.coupsAdversaireComplets(especeAdv)) {
            for (String moveId : smogon.topMovesShowdownId()) {
                // Apprise seulement par œuf / tuteur : pas sur Tropimon
                if (BattleStateTracker.seulementOeufOuTuteur(especeAdv, moveId)) continue;
                if (!reveleIds.contains(moveId)) {
                    MoveTemplate t = Moves.INSTANCE.getByName(moveId);
                    if (t != null) aAfficher.add(t);
                }
            }
        }

        if (!aAfficher.isEmpty()) {
            y += 4;
            String cibleAdv = ObservationCollector.getCibleMorphingAdversaire();
            dessinerTexte(cibleAdv != null ? "Capacités adverses (copie de ton " + nomEspece(cibleAdv) + ") :"
                : "Capacités adverses :", x, y, COULEUR_DANGER);
            y += hauteurLigne;

            // Verrou Choix : objet Choix + un coup déjà utilisé depuis son entrée
            String objetAdv = adversaire.getObjet();
            String verrou = ObservationCollector.getCoupVerrouAdversaire();
            if (objetAdv != null && objetAdv.contains("Choix") && verrou != null) {
                MoveTemplate tv = Moves.INSTANCE.getByName(verrou);
                String nomVerrou = tv != null ? tv.getDisplayName().getString() : verrou;
                boolean sur = ObservationCollector.estObjetConfirme(adversaireBase.getEspece());
                dessinerTexte(String.format("Verrou Choix%s : %s", sur ? "" : "?", nomVerrou), x, y, 0xFFAA00);
                y += hauteurLigne;
            }

            // Abris consécutifs : le suivant a 1/3^n de chances de réussir
            int abris = ObservationCollector.getCompteurAbrisAdversaire();
            if (false && abris >= 1) {
                double chance = 100.0 / Math.pow(3, abris);
                dessinerTexte(String.format("Abri x%d → prochain ~%.0f%%", abris, chance), x, y, COULEUR_TEXTE);
                y += hauteurLigne;
            }
            y -= hauteurLigne;
            y += hauteurLigne;

            for (MoveTemplate template : aAfficher) {
                boolean estRevele = reveleIds.contains(template.getName());
                com.tropimon.tropicalc.calc.Move capaciteAdv = convertirTemplate(template);
                String nom = template.getDisplayName().getString();
                String ligne;
                int couleur = estRevele ? COULEUR_REVELE : COULEUR_TEXTE;
                // Mon Clone : effet de son attaque dessus (violet, à droite)
                String suffixeClone = null;

                // PP restants (max compétitif = base x1.6 avec PP Max)
                String suffixePp = "";
                if (estRevele) {
                    int max = (int) Math.floor(template.getPp() * 1.6);
                    int restants = Math.max(0, max - ObservationCollector.getPpUtilises(especeAdv, template.getName()));
                    suffixePp = String.format(" | PP %d/%d", restants, max);
                }

                if (capaciteAdv == null || capaciteAdv.estCapaciteDeStatut()) {
                    ligne = (estRevele ? "✓ " : "") + nom + " : statut" + suffixePp;
                    if (FieldTracker.joueurAUnClone() && statutBloqueParClone(adversaire, template.getName())) {
                        suffixeClone = " (échoue : clone)";
                    }
                } else {
                    // Fulgurayon : +1 Attaque Spéciale GARANTI dès son lancement
                    // (tour de charge, ou immédiatement sous la pluie) - pas
                    // conditionnel comme Prise de Bec, donc appliqué directement
                    // au calcul plutôt que d'afficher deux scénarios.
                    boolean estFulgurayon = "electroshot".equals(template.getName());
                    if (estFulgurayon) adversaire.modifierStage(Stat.ATTAQUE_SPE, 1);
                    DamageCalculator.Resultat r;
                    try {
                        r = DamageCalculator.calculer(adversaire, joueur, capaciteAdv, field, field.getEcransJoueur(), false);
                    } finally {
                        if (estFulgurayon) adversaire.modifierStage(Stat.ATTAQUE_SPE, -1);
                    }
                    if (r.immunise) {
                        ligne = (estRevele ? "✓ " : "") + nom + " : immunisé" + suffixePp;
                    } else {
                        Stat statAtk = capaciteAdv.getCategorie() == com.tropimon.tropicalc.calc.Move.Categorie.PHYSIQUE
                            ? Stat.ATTAQUE : Stat.ATTAQUE_SPE;
                        String marq = adversaire.estCorrigee(statAtk) ? "~" : "";
                        String suffixeBoost = estFulgurayon ? " (+1)" : "";
                        ligne = String.format("%s%s : %s%.0f%% - %.0f%%%s%s%s",
                            estRevele ? "✓ " : "", nom, marq, r.pourcentageMin, r.pourcentageMax, suffixeBoost,
                            texteKO(r, adversaire, joueur, capaciteAdv, field, false), suffixePp);
                        if (FieldTracker.getFutureSightJoueurTours() == 1) {
                            ligne += texteKOAvecPrescience(r, prescienceSurMoi, joueur.getPvActuels());
                        }
                        if (r.koGaranti) couleur = COULEUR_KO;
                        else if (r.koPossible && !estRevele) couleur = 0xFFAA00;
                        if (FieldTracker.joueurAUnClone()) suffixeClone = texteClone(adversaire, joueur, capaciteAdv, r, true);

                        // Prise de Bec / Branchicrok : double puissance si
                        // l'adversaire attaque avant moi. Affiche les DEUX
                        // scénarios plutôt que de deviner l'ordre d'action,
                        // qui dépend aussi de la capacité que JE choisirai.
                        if ("boltbeak".equals(template.getName()) || "fishiousrend".equals(template.getName())) {
                            DamageCalculator.Resultat avant = calculerAvecPuissanceForcee(
                                adversaire, joueur, capaciteAdv, 170, field, field.getEcransJoueur());
                            DamageCalculator.Resultat apres = calculerAvecPuissanceForcee(
                                adversaire, joueur, capaciteAdv, 85, field, field.getEcransJoueur());
                            ligne = String.format("%s%s (avt) : %.0f%%-%.0f%% | (après) : %.0f%%-%.0f%%%s",
                                estRevele ? "✓ " : "", nom,
                                avant.pourcentageMin, avant.pourcentageMax,
                                apres.pourcentageMin, apres.pourcentageMax, suffixePp);
                        }

                        // Laser Hasard : 30% de chances de doubler sa puissance
                        // (80 -> 160) pour le tour en cours - chance aléatoire pure,
                        // ni conditionnelle ni garantie. Affiche la valeur normale
                        // puis, entre parenthèses, la valeur si ça double.
                        if ("ficklebeam".equals(template.getName())) {
                            DamageCalculator.Resultat boostee = calculerAvecPuissanceForcee(
                                adversaire, joueur, capaciteAdv, 160, field, field.getEcransJoueur());
                            ligne = String.format("%s%s : %.0f%% - %.0f%% (%.0f%% - %.0f%%)%s",
                                estRevele ? "✓ " : "", nom,
                                r.pourcentageMin, r.pourcentageMax,
                                boostee.pourcentageMin, boostee.pourcentageMax, suffixePp);
                        }

                        // Hypothèse objet offensif quasi-certain (> 50% d'usage Smogon) :
                        // fourchette de dégâts SI l'adversaire tenait cet objet, en bleu.
                        // Uniquement si l'objet n'est pas déjà un fait confirmé (sinon
                        // le calcul principal l'inclut déjà).
                        String ligneHypo = ligneHypotheseObjet(adversaire, joueur, capaciteAdv, field,
                            especeAdv, smogon, statAtk == Stat.ATTAQUE);
                        if (ligneHypo != null) {
                            dessinerTexte(ligne, x, y, couleur);
                            int largeurLigne = client.textRenderer.getWidth(ligne);
                            dessinerTexte(ligneHypo, x + largeurLigne, y, COULEUR_MOUCHOIR);
                            if (suffixeClone != null) {
                                dessinerTexte(suffixeClone, x + largeurLigne + client.textRenderer.getWidth(ligneHypo),
                                    y, COULEUR_CLONE);
                            }
                            y += hauteurLigne;
                            continue;
                        }
                    }
                }
                dessinerTexte(ligne, x, y, couleur);
                if (suffixeClone != null) dessinerTexte(suffixeClone, x + client.textRenderer.getWidth(ligne), y, COULEUR_CLONE);
                y += hauteurLigne;
            }
        }

        // --- Projection des dégâts résiduels adverses (cœur du stall) ---
        boolean objetSur = ObservationCollector.estObjetConfirme(adversaireBase.getEspece());
        boolean talentConfirmeAdv = ObservationCollector.getTalentConfirme(adversaireBase.getEspece()) != null;
        java.util.Set<String> talentsPossiblesAdv = ObservationCollector.getTalentsReelsEspece(adversaireBase);
        boolean soinPoisonIncertainAdv = !talentConfirmeAdv
            && talentsPossiblesAdv != null && talentsPossiblesAdv.contains("Soin Poison");
        ResidualProjector.Projection proj = ResidualProjector.projeter(adversaire, field.getMeteo(), objetSur,
            ObservationCollector.getCompteurToxikProchainAdversaire(),
            ObservationCollector.isAdversaireSalaison(),
            ObservationCollector.isAdversaireVampigraine(),
            talentConfirmeAdv, soinPoisonIncertainAdv);
        if (proj != null) {
            y += 4;
            String ligneProj;
            int couleurProj;
            if (proj.netPremierTourPct() > 0) {
                ligneProj = proj.toursAvantKO() > 0
                    ? String.format("Résiduel : -%.0f%%/t (%s) → KO ~%d tours",
                        proj.netPremierTourPct(), proj.detail(), proj.toursAvantKO())
                    : String.format("Résiduel : -%.0f%%/t (%s)",
                        proj.netPremierTourPct(), proj.detail());
                couleurProj = COULEUR_REVELE;
            } else {
                boolean sourceConfirmee = objetSur || talentConfirmeAdv;
                ligneProj = String.format("Résiduel : +%.0f%%/t (%s)%s",
                    -proj.netPremierTourPct(), proj.detail(),
                    sourceConfirmee ? " : régénère" : "");
                couleurProj = sourceConfirmee ? 0xFFAA00 : COULEUR_TEXTE;
            }
            dessinerTexte(ligneProj, x, y, couleurProj);
            y += hauteurLigne;
        }

        // --- Projection résiduelle du joueur : anticiper sa propre mort ---
        // L'objet et le talent du joueur sont réels, jamais estimés
        ResidualProjector.Projection projJoueur = ResidualProjector.projeter(joueur, field.getMeteo(), true,
            ObservationCollector.getCompteurToxikProchainJoueur(),
            ObservationCollector.isJoueurSalaison(),
            ObservationCollector.isJoueurVampigraine(), true, false);
        if (projJoueur != null) {
            if (proj == null) y += 4;
            String ligneToi;
            int couleurToi;
            if (projJoueur.netPremierTourPct() > 0) {
                ligneToi = projJoueur.toursAvantKO() > 0
                    ? String.format("Résiduel toi : -%.0f%%/t (%s) → KO ~%d tours",
                        projJoueur.netPremierTourPct(), projJoueur.detail(), projJoueur.toursAvantKO())
                    : String.format("Résiduel toi : -%.0f%%/t (%s)",
                        projJoueur.netPremierTourPct(), projJoueur.detail());
                couleurToi = projJoueur.toursAvantKO() > 0 && projJoueur.toursAvantKO() <= 2
                    ? COULEUR_KO : 0xFFAA00;
            } else {
                ligneToi = String.format("Résiduel toi : +%.0f%%/t (%s)",
                    -projJoueur.netPremierTourPct(), projJoueur.detail());
                couleurToi = COULEUR_REVELE;
            }
            dessinerTexte(ligneToi, x, y, couleurToi);
            y += hauteurLigne;
        }

        // --- Section 3 : set estimé ---
        if (smogon != null && !smogon.topSpreads().isEmpty()) {
            y += 4;
            com.tropimon.tropicalc.calc.ProfilAdversaire profil = ObservationCollector.getProfil(especeAdv);

            // Parmi les 3 spreads Smogon les plus populaires, affiche celui
            // qui reste cohérent avec les dégâts déjà observés (au lieu de
            // toujours montrer le #1 même après une observation qui le
            // contredit). Repli sur le #1 si aucune observation ou si aucun
            // des 3 ne reste cohérent (set hors du top 3, ou EV pas encore
            // assez resserrés pour trancher).
            SmogonDataLoader.ParsedSpread top = smogon.topSpreads().get(0);
            boolean deduitParObservation = false;
            // Répartition retenue d'après la vitesse et les dégâts observés
            SmogonDataLoader.ParsedSpread retenu = ObservationCollector.getSpreadRetenu(especeAdv);
            if (retenu != null && retenu != top && smogon.topSpreads().contains(retenu)) {
                top = retenu;
                deduitParObservation = true;
            }
            boolean aUneObservation = profil != null && profil.getNbObservations() > 0;
            boolean aUneVitesseObservee = ObservationCollector.getVitesseMinObservee(especeAdv) > 0;
            if (ObservationCollector.PROFIL_ANCIEN_ACTIF && profil != null && (aUneObservation || aUneVitesseObservee)) {
                SmogonDataLoader.ParsedSpread choisi = profil.spreadPlusProbable(smogon.topSpreads(), 3, adversaire);
                if (choisi != null) {
                    deduitParObservation = choisi != smogon.topSpreads().get(0);
                    top = choisi;
                }
            }

            dessinerTexte("Set estimé :", x, y, COULEUR_TITRE);
            y += hauteurLigne;
            // Toutes les EV non nulles : un set offensif (252 Atq / 252 Vit)
            // n'affiche plus « HP 0 | Def 0 | DéfSpé 0 », qui semblait vide
            dessinerTexte(texteSpread(top), x, y, deduitParObservation ? COULEUR_REVELE : COULEUR_TEXTE);
            y += hauteurLigne;

            if (ObservationCollector.PROFIL_ANCIEN_ACTIF && profil != null && profil.getNbObservations() >= 3) {
                StatHypothesis hypDef = profil.defense.nombreObservations >= profil.defenseSpe.nombreObservations
                    ? profil.defense : profil.defenseSpe;
                dessinerTexte(String.format("Inférence Def EV %d-%d", hypDef.evMin, hypDef.evMax), x, y, COULEUR_TEXTE);
                y += hauteurLigne;
            }

            // Talent : seulement quand on le connaît
            String talentConnu = ObservationCollector.getTalentConnuTexte(especeAdv);
            if (talentConnu != null) {
                dessinerTexte(talentConnu, x, y, talentConnu.endsWith("✓") ? COULEUR_REVELE : COULEUR_TEXTE);
                y += hauteurLigne;
            }

            // Objet : uniquement affiché quand on SAIT (jamais une supposition).
            // Casque Brut / Restes : détectés par le motif de chip/soin.
            // Mouchoir Choix : il agit avant alors que sa vitesse max sans objet
            // ne le permettrait pas. Bandeau/Lunettes Choix : ratio net x1.5.
            // Orbe Vie : ratio net x1.3 + son propre recul de ~10% le même tour.
            String objetConfirme = ObservationCollector.getObjetConfirme(especeAdv);
            boolean objetRetire = ObservationCollector.estObjetConfirme(especeAdv) && objetConfirme == null;
            if (objetConfirme != null) {
                String raison = ObservationCollector.getRaisonObjet(especeAdv);
                dessinerTexte("Objet confirmé : " + objetConfirme + " ✓"
                    + (raison != null ? " (" + raison + ")" : "")
                    + " [" + com.tropimon.tropicalc.ModToggle.nomToucheAnnuler() + " : annuler]",
                    x, y, COULEUR_REVELE);
                y += hauteurLigne;
            } else if (objetRetire) {
                dessinerTexte("Objet confirmé : aucun (retiré)", x, y, COULEUR_REVELE);
                y += hauteurLigne;
            }
            // Objet probable : désigné par les dégâts (EV supposés Smogon) ou
            // par Smogon (Évoluroc), sans preuve. Utilisé dans les calculs.
            String objetProbable = ObservationCollector.getObjetProbable(especeAdv);
            if (objetProbable != null && objetConfirme == null && !objetRetire) {
                String raisonProbable = ObservationCollector.getRaisonObjetProbable(especeAdv);
                dessinerTexte("Objet supposé : " + objetProbable
                    + (raisonProbable != null ? " (" + raisonProbable + ")" : "")
                    + ", pris en compte dans les dégâts", x, y, COULEUR_GRIS);
                y += hauteurLigne;
            }
            // Set moins offensif que l'estimation, mesuré sur ses coups
            String plafond = ObservationCollector.getPlafondOffensifTexte(especeAdv);
            if (plafond != null) {
                dessinerTexte("Set " + plafond + " (mesuré sur ses coups)",
                    x, y, COULEUR_GRIS);
                y += hauteurLigne;
            }
            // Talent désigné par mes dégâts
            String talentProbable = ObservationCollector.getTalentProbable(especeAdv);
            if (talentProbable != null) {
                dessinerTexte("Talent supposé : " + talentProbable + " (seul qui explique tes dégâts)",
                    x, y, COULEUR_GRIS);
                y += hauteurLigne;
            }
            // Résistance mesurée sur mes coups (PV x défense)
            String resistance = ObservationCollector.getFacteurDefensifTexte(especeAdv);
            if (resistance != null) {
                dessinerTexte("Set " + resistance + " (mesuré sur tes coups)", x, y, COULEUR_GRIS);
                y += hauteurLigne;
            }
            // Preuve qu'il n'a pas d'objet Choix : deux capacités différentes
            // sans sortir du terrain (inutile si un autre objet est confirmé)
            String preuvePasChoix = ObservationCollector.getPreuvePasChoix(especeAdv);
            if (preuvePasChoix != null && objetConfirme == null && !objetRetire) {
                dessinerTexte("Pas d'objet Choix : " + preuvePasChoix, x, y, COULEUR_REVELE);
                y += hauteurLigne;
            }
            // Objet défensif supposé démenti par mes dégâts
            String preuveExclusion = ObservationCollector.getPreuveExclusionObjet(especeAdv);
            if (preuveExclusion != null && objetConfirme == null && !objetRetire) {
                dessinerTexte(Character.toUpperCase(preuveExclusion.charAt(0)) + preuveExclusion.substring(1),
                    x, y, COULEUR_REVELE);
                y += hauteurLigne;
            }
        }

        // Lignes trop longues : coupées et les suivantes décalées vers le bas.
        y += couperLignesTropLongues(client, x, hauteurLigne);

        // --- Cadre adaptatif : taille calculée sur le contenu réellement bufferisé ---
        int largeurContenu = 0;
        for (LigneTexte l : lignesAffichage) {
            int droite = (l.x() - x) + client.textRenderer.getWidth(l.texte());
            largeurContenu = Math.max(largeurContenu, droite);
        }
        for (LigneIcone ic : iconesAffichage) {
            int droite = (ic.x() - x) + 10;   // icônes affichées à 10px
            largeurContenu = Math.max(largeurContenu, droite);
        }
        for (LigneRect rr : rectsAffichage) largeurContenu = Math.max(largeurContenu, (rr.x() - x) + rr.w());
        int largeurCadre = largeurContenu + 8;
        int hauteurCadre = (y + 4) - yDebutCadre;

        context.fill(xDebutCadre, yDebutCadre, xDebutCadre + largeurCadre, yDebutCadre + hauteurCadre, 0xC0101010);
        drawBorder(context, xDebutCadre, yDebutCadre, largeurCadre, hauteurCadre, 0xFFE8B84B);

        // Dessin réel, par-dessus le cadre qui vient d'être posé : pastilles
        // (fonds et carrés), leurs icônes, puis le texte
        for (LigneRect rr : rectsAffichage) {
            context.fill(rr.x(), rr.y(), rr.x() + rr.w(), rr.y() + rr.h(), rr.couleur());
        }
        for (LigneTexture lt : texturesAffichage) {
            context.drawTexture(lt.id(), lt.x(), lt.y(), lt.taille(), lt.taille(), 0, 0, 16, 16, 16, 16);
        }
        for (LigneTexte l : lignesAffichage) {
            context.drawText(client.textRenderer, Text.literal(l.texte()), l.x(), l.y(), l.couleur(), true);
        }
        for (LigneIcone ic : iconesAffichage) {
            context.drawTexture(TEXTURES_ICONES[ic.type()], ic.x(), ic.y(), 10, 10, 0, 0, 16, 16, 16, 16);
        }
    }

    /**
     * Coupe les lignes plus larges que l'écran (ou 300 px) aux espaces et décale
     * vers le bas tout ce qui suit (texte et icônes). Renvoie la hauteur ajoutée.
     */
    private int couperLignesTropLongues(MinecraftClient client, int x, int hauteurLigne) {
        int largeurMax = Math.min(300, client.getWindow().getScaledWidth() - x - 12);
        if (largeurMax < 80) return 0;
        // Lignes supplémentaires nécessaires pour chaque hauteur d'origine.
        java.util.TreeMap<Integer, Integer> extras = new java.util.TreeMap<>();
        java.util.Map<LigneTexte, List<String>> morceaux = new java.util.IdentityHashMap<>();
        for (LigneTexte l : lignesAffichage) {
            int dispo = largeurMax - (l.x() - x);
            if (client.textRenderer.getWidth(l.texte()) <= dispo || dispo < 40) continue;
            List<String> parts = new ArrayList<>();
            StringBuilder courant = new StringBuilder();
            for (String mot : l.texte().split(" ")) {
                String essai = courant.length() == 0 ? mot : courant + " " + mot;
                if (courant.length() > 0 && client.textRenderer.getWidth(essai) > dispo) {
                    parts.add(courant.toString());
                    courant = new StringBuilder("  " + mot);   // retrait des lignes de suite
                } else {
                    courant = new StringBuilder(essai);
                }
            }
            if (courant.length() > 0) parts.add(courant.toString());
            if (parts.size() > 1) {
                morceaux.put(l, parts);
                extras.merge(l.y(), parts.size() - 1, Math::max);
            }
        }
        if (extras.isEmpty()) return 0;
        java.util.function.IntUnaryOperator decalage = yOrig -> {
            int d = 0;
            for (var e : extras.headMap(yOrig, false).entrySet()) d += e.getValue() * hauteurLigne;
            return d;
        };
        List<LigneTexte> nouvelles = new ArrayList<>();
        for (LigneTexte l : lignesAffichage) {
            int y0 = l.y() + decalage.applyAsInt(l.y());
            List<String> parts = morceaux.get(l);
            if (parts == null) {
                nouvelles.add(new LigneTexte(l.texte(), l.x(), y0, l.couleur()));
            } else {
                for (int i = 0; i < parts.size(); i++) {
                    nouvelles.add(new LigneTexte(parts.get(i), l.x(), y0 + i * hauteurLigne, l.couleur()));
                }
            }
        }
        lignesAffichage.clear();
        lignesAffichage.addAll(nouvelles);
        List<LigneIcone> icones = new ArrayList<>();
        for (LigneIcone ic : iconesAffichage) {
            icones.add(new LigneIcone(ic.type(), ic.x(), ic.y() + decalage.applyAsInt(ic.y())));
        }
        iconesAffichage.clear();
        iconesAffichage.addAll(icones);
        List<LigneRect> rects = new ArrayList<>();
        for (LigneRect rr : rectsAffichage) {
            rects.add(new LigneRect(rr.x(), rr.y() + decalage.applyAsInt(rr.y() + 1), rr.w(), rr.h(), rr.couleur()));
        }
        rectsAffichage.clear();
        rectsAffichage.addAll(rects);
        List<LigneTexture> textures = new ArrayList<>();
        for (LigneTexture lt : texturesAffichage) {
            textures.add(new LigneTexture(lt.id(), lt.x(), lt.y() + decalage.applyAsInt(lt.y()), lt.taille()));
        }
        texturesAffichage.clear();
        texturesAffichage.addAll(textures);
        int total = 0;
        for (int v : extras.values()) total += v * hauteurLigne;
        return total;
    }

    /** Contour rectangulaire simple, 1px, style cohérent avec le panneau PvP. */
    private static void drawBorder(DrawContext context, int x, int y, int w, int h, int couleur) {
        context.fill(x, y, x + w, y + 1, couleur);
        context.fill(x, y + h - 1, x + w, y + h, couleur);
        context.fill(x, y, x + 1, y + h, couleur);
        context.fill(x + w - 1, y, x + w, y + h, couleur);
    }

    /**
     * Si le set Smogon de cette espèce joue un objet offensif (Orbe Vie,
     * Bandeau/Lunettes Choix) plus de 50% du temps, et que ce n'est pas déjà
     * un fait confirmé, retourne la fourchette de dégâts hypothétique avec
     * cet objet — sinon null. Ne mute pas durablement le Pokémon (objet
     * restauré après le calcul).
     */
    /** Espèce (id Showdown) -> objet à toujours proposer entre parenthèses. */
    private static final java.util.Map<String, String> OBJET_HYPOTHESE_FORCE = java.util.Map.of(
        "lokix", "Bandeau Choix");

    /**
     * Mes PV restants après le recul de la capacité et l'Orbe Vie, {min, max}
     * en PV (min avec le plus gros jet). Null si ni recul ni Orbe Vie.
     * Recul = dégâts réellement infligés (plafonnés à ses PV) x fraction,
     * arrondi comme Showdown ; Orbe Vie = 1/10 de mes PV max.
     * Tête de Roc annule le recul, Garde Magik les deux.
     */
    private static int[] pvApresReculEtOrbe(Pokemon joueur, Pokemon adversaire,
                                            com.tropimon.tropicalc.calc.Move capacite,
                                            DamageCalculator.Resultat r) {
        if (r == null || r.immunise || r.degatsMax <= 0) return null;
        String talent = joueur.getTalent();
        if ("Garde Magik".equals(talent)) return null;
        String id = capacite.getNom() == null ? "" : capacite.getNom();
        // Fractions de recul des données Showdown (Rapace 33/100, Fracass'Tête 1/2...)
        int[] fraction = com.tropimon.tropicalc.calc.DrapeauxCapacites.RECUL.get(id);
        int num = fraction == null ? 0 : fraction[0];
        int den = fraction == null ? 1 : fraction[1];
        if ("Tête de Roc".equals(talent)) num = 0;
        // Coûts fixes en PV (pas du recul : Tête de Roc n'y change rien)
        int pvMax = joueur.getPvMax();
        int fixe = com.tropimon.tropicalc.calc.DrapeauxCapacites.RECUL_PV_MAX.contains(id) ? (pvMax + 1) / 2 : 0;
        int orbe = "Orbe Vie".equals(joueur.getObjet()) ? Math.max(1, pvMax / 10) : 0;
        if (num == 0 && fixe == 0 && orbe == 0) return null;
        int pvAdv = adversaire.getPvActuels() > 0 ? adversaire.getPvActuels() : adversaire.getPvMax();
        int infligeMin = Math.min(r.degatsMin, pvAdv);
        int infligeMax = Math.min(r.degatsMax, pvAdv);
        int reculMin = num == 0 ? 0 : Math.max(1, (int) Math.round((double) infligeMin * num / den));
        int reculMax = num == 0 ? 0 : Math.max(1, (int) Math.round((double) infligeMax * num / den));
        int pv = joueur.getPvActuels();
        return new int[]{Math.max(0, pv - reculMax - fixe - orbe), Math.max(0, pv - reculMin - fixe - orbe)};
    }

    // --- Clone (Substitute) ---
    // Attaques de statut sonores ou qui passent quand même (Hurlement...)
    private static final java.util.Set<String> STATUT_TRAVERSE_CLONE = java.util.Set.of(
        "roar", "whirlwind", "sing", "growl", "screech", "perishsong", "partingshot", "nobleroar",
        "metalsound", "supersonic", "grasswhistle", "confide", "healbell", "snarl", "eeriespell");
    // Cibles d'une attaque qui vise l'adversaire (données Cobblemon / Showdown)
    private static final java.util.Set<String> CIBLES_ADVERSAIRE = java.util.Set.of(
        "normal", "any", "adjacentfoe", "alladjacentfoes", "alladjacent", "randomnormal");

    /** Sonore ou attaquant avec Infiltration : passe à travers le Clone. */
    private static boolean traverseClone(Pokemon attaquant, String id) {
        return "Infiltration".equals(attaquant.getTalent())
            || (id != null && (com.tropimon.tropicalc.calc.DrapeauxCapacites.SON.contains(id) || STATUT_TRAVERSE_CLONE.contains(id)));
    }

    /** Attaque de statut visant l'adversaire, bloquée par son Clone. */
    private static boolean statutBloqueParClone(Pokemon attaquant, String id) {
        if (id == null || traverseClone(attaquant, id)) return false;
        try {
            MoveTemplate t = Moves.INSTANCE.getByName(id);
            if (t == null) return false;
            Object cible = t.getClass().getMethod("getTarget").invoke(t);
            if (cible == null) return false;
            String c = cible.toString().toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z]", "");
            return CIBLES_ADVERSAIRE.contains(c);
        } catch (Throwable e) {
            return false;
        }
    }

    /**
     * « (casse le clone) », « (casse le clone : 44 % de chance) »,
     * « (clone tient : 60-71 % du clone) » ou « (traverse le clone) ».
     * Le Clone a 1/4 des PV max du défenseur.
     */
    private static String texteClone(Pokemon attaquant, Pokemon defenseur,
                                     com.tropimon.tropicalc.calc.Move capacite, DamageCalculator.Resultat r,
                                     boolean cloneDuJoueur) {
        if (r == null || r.immunise || r.degatsParRoll == null || r.degatsParRoll.length == 0) return null;
        if (traverseClone(attaquant, capacite.getNom())) return " (traverse le clone)";
        int pvClone = Math.max(1, defenseur.getPvMax() / 4);
        // Clone déjà touché : comparé à ce qu'il en reste, pas à un Clone neuf
        // (Drascore du 28/12 : trois coups pour le casser, toujours « tient »)
        var reste = FieldTracker.getResteClone(cloneDuJoueur);
        double chance = reste.chanceDeCasser(r.degatsParRoll, pvClone);
        if (chance > 0.9999) return " (casse le clone)";
        if (chance < 0.0001) {
            String degats = String.format(" (clone tient : %d-%d %%",
                Math.round(100.0 * r.degatsMin / pvClone), Math.round(100.0 * r.degatsMax / pvClone));
            return reste.estNeuf() ? degats + " du clone)"
                : degats + String.format(", reste %d-%d %%)", Math.round(100 * reste.getBas()), Math.round(100 * reste.getHaut()));
        }
        return String.format(" (casse le clone : %d %% de chance)", Math.max(1, Math.min(99, Math.round(100 * chance))));
    }

    private static String ligneHypotheseObjet(Pokemon adversaire, Pokemon joueur,
                                               com.tropimon.tropicalc.calc.Move capacite, Field field,
                                               String espece, SmogonDataLoader.SmogonPokemonData smogon,
                                               boolean estPhysique) {
        if (ObservationCollector.estObjetConfirme(espece)) return null;   // déjà un fait connu
        // Objet imposé sur Tropimon quelles que soient les stats Smogon
        // (Gambex : presque tous en Bandeau Choix, demandé le 29/10)
        String objetProbable = OBJET_HYPOTHESE_FORCE.get(espece == null ? "" : espece.toLowerCase(java.util.Locale.ROOT));
        if (objetProbable == null) {
            if (smogon == null || smogon.topItemsShowdownId().isEmpty()) return null;
            if (smogon.topItemUsageFraction() < 0.5) return null;
            objetProbable = com.tropimon.tropicalc.calc.ShowdownIdMapper.objet(smogon.topItemsShowdownId().get(0));
        }
        if (objetProbable == null) return null;
        boolean estOrbeVie = "Orbe Vie".equals(objetProbable);
        boolean estBandeau = "Bandeau Choix".equals(objetProbable);
        boolean estLunettes = "Lunettes Choix".equals(objetProbable);
        if (!estOrbeVie && !estBandeau && !estLunettes) return null;
        if (estBandeau && !estPhysique) return null;
        if (estLunettes && estPhysique) return null;
        // Objet déjà écarté par un fait : plus de pire cas à prévoir
        if ((estBandeau || estLunettes) && ObservationCollector.estChoixExclu(espece)) return null;
        if (estOrbeVie && ObservationCollector.estOrbeVieExclue(espece)) return null;

        // Déjà l'objet actif : le range normal l'inclut déjà, pas la peine de redire
        if (objetProbable.equals(adversaire.getObjet())) return null;

        String objetOriginal = adversaire.getObjet();
        adversaire.setObjet(objetProbable);
        DamageCalculator.Resultat hypo = DamageCalculator.calculer(adversaire, joueur, capacite, field, field.getEcransJoueur(), false);
        adversaire.setObjet(objetOriginal);

        if (hypo.immunise) return null;
        return String.format(" (%.0f%% - %.0f%%)", hypo.pourcentageMin, hypo.pourcentageMax);
    }

    /**
     * " | 2HKO 78 %" : chances de K.O. de ce calcul (modèle Showdown : jets,
     * PV actuels, Restes, brûlure, poison, Toxik, sable...), "" si aucune.
     */
    static String texteKO(DamageCalculator.Resultat r, Pokemon attaquant, Pokemon defenseur,
                          com.tropimon.tropicalc.calc.Move capacite, Field terrain, boolean defenseurAdverse) {
        return texteKO(r, attaquant, defenseur, capacite, terrain, defenseurAdverse, false);
    }

    /**
     * @param defenseurEntre le défenseur est un Pokémon de mon équipe qui
     *                       entrerait (écran de switch) : ni Salaison ni
     *                       Vampigraine, compteur Toxik repart à 1
     */
    static String texteKO(DamageCalculator.Resultat r, Pokemon attaquant, Pokemon defenseur,
                          com.tropimon.tropicalc.calc.Move capacite, Field terrain, boolean defenseurAdverse,
                          boolean defenseurEntre) {
        if (r == null || r.immunise || r.degatsParRoll.length == 0) return "";
        // Tête de Gel / Fantômasque intacts : le coup n'inflige pas ses jets
        if (r.degatsMax != r.degatsParRoll[r.degatsParRoll.length - 1]) return "";
        // Fermeté / Ceinture Focus à pleins PV : pas d'OHKO, le HUD le dit déjà
        boolean protege = r.degatsParRoll[0] >= defenseur.getPvActuels() && !r.koGaranti;
        int toxik = defenseurEntre ? 1 : defenseurAdverse ? ObservationCollector.getCompteurToxikProchainAdversaire()
            : ObservationCollector.getCompteurToxikProchainJoueur();
        boolean salaison = !defenseurEntre && (defenseurAdverse ? ObservationCollector.isAdversaireSalaison()
            : ObservationCollector.isJoueurSalaison());
        boolean vampigraine = !defenseurEntre && (defenseurAdverse ? ObservationCollector.isAdversaireVampigraine()
            : ObservationCollector.isJoueurVampigraine());
        com.tropimon.tropicalc.calc.ChancesKO.Resultat ko = com.tropimon.tropicalc.calc.ChancesKO.calculer(
            r.degatsParRoll, attaquant, defenseur, capacite, terrain, toxik, salaison, vampigraine);
        if (protege && ko.n() == 1) return "";
        String t = ko.texte();
        if (t.isEmpty()) return "";

        return " | " + t;
    }

    // Prescience en cours (recalculée à chaque image)
    private DamageCalculator.Resultat prescienceSurAdv = null;
    private DamageCalculator.Resultat prescienceSurMoi = null;
    private String prescienceSurAdvKO = "";
    private String prescienceSurMoiKO = "";

    /** « Rigide | 252 Atq / 4 DéfSpé / 252 Vit » : nature puis EV non nulles. */
    private static String texteSpread(SmogonDataLoader.ParsedSpread sp) {
        StringBuilder evs = new StringBuilder();
        int[] valeurs = {sp.hpEv(), sp.atkEv(), sp.defEv(), sp.spaEv(), sp.spdEv(), sp.speEv()};
        String[] noms = {"PV", "Atq", "Déf", "AtqSpé", "DéfSpé", "Vit"};
        for (int i = 0; i < valeurs.length; i++) {
            if (valeurs[i] <= 0) continue;
            if (evs.length() > 0) evs.append(" / ");
            evs.append(valeurs[i]).append(' ').append(noms[i]);
        }
        com.tropimon.tropicalc.calc.Nature n = ShowdownIdMapper.nature(sp.natureShowdownId());
        String nature = null;
        if (n != null) {
            nature = n.name().charAt(0) + n.name().substring(1).toLowerCase(java.util.Locale.ROOT);
            nature = switch (nature) {
                case "Assure" -> "Assuré";
                case "Lache" -> "Lâche";
                case "Naif" -> "Naïf";
                default -> nature;
            };
        }
        return (nature != null ? nature + " | " : "") + (evs.length() > 0 ? evs : "aucune EV");
    }

    private static String quandPrescience(int tours) {
        return tours <= 1 ? "frappe à la fin de ce tour" : "frappe à la fin du tour prochain";
    }

    private String texteDegatsPrescience(DamageCalculator.Resultat r) {
        if (r == null) return "";
        if (r.immunise) return " : immunisé";
        String ko = r == prescienceSurAdv ? prescienceSurAdvKO : prescienceSurMoiKO;
        return String.format(" : %.0f%% - %.0f%%%s", r.pourcentageMin, r.pourcentageMax, ko);
    }

    /**
     * " | +Prescience : K.O. 62 %" : chance que ce coup puis la Prescience
     * (fin du tour) mettent K.O., jets indépendants. Rien si le coup seul
     * suffit toujours, ou si la somme ne peut pas suffire.
     */
    static String texteKOAvecPrescience(DamageCalculator.Resultat coup, DamageCalculator.Resultat fs, int pv) {
        if (coup == null || fs == null || coup.immunise || fs.immunise
                || coup.degatsParRoll.length == 0 || fs.degatsParRoll.length == 0 || pv <= 0) return "";
        if (coup.degatsParRoll[0] >= pv) return "";
        int ko = 0;
        int total = coup.degatsParRoll.length * fs.degatsParRoll.length;
        for (int a : coup.degatsParRoll) for (int b : fs.degatsParRoll) if (a + b >= pv) ko++;
        if (ko == 0) return "";
        return ko == total ? " | +Prescience : K.O. garanti"
            : " | +Prescience : K.O. " + com.tropimon.tropicalc.calc.ChancesKO.pourcent((double) ko / total);
    }

    /** Une de mes capacités à afficher : nom affiché et capacité de calcul. */
    private record CapaciteAffichee(String nom, com.tropimon.tropicalc.calc.Move capacite) {
    }

    /**
     * Capacités probables d'une espèce (connues en combat, puis Smogon) :
     * repli pour un Métamorph transformé tant que le menu d'attaque n'a pas
     * été lu. Au plus 6.
     */
    static List<String> capacitesProbables(String espece) {
        LinkedHashSet<String> ids = new LinkedHashSet<>();
        for (MoveTemplate t : ObservationCollector.getCoupsAdversaireReveles(espece)) ids.add(t.getName());
        if (ids.size() >= 4 || ObservationCollector.coupsAdversaireComplets(espece)) return new ArrayList<>(ids);
        SmogonDataLoader.SmogonPokemonData smogon = SmogonDataLoader.getDonnees(espece);
        if (smogon != null) {
            for (String id : smogon.topMovesShowdownId()) {
                if (!BattleStateTracker.seulementOeufOuTuteur(espece, id)) ids.add(id);
            }
        }
        List<String> r = new ArrayList<>(ids);
        return r.size() > 6 ? r.subList(0, 6) : r;
    }

    /** Nom affiché d'une espèce ("hydrapple" -> "Pomdorochi"), l'id à défaut. */
    static String nomEspece(String espece) {
        try {
            String nom = Text.translatable("cobblemon.species." + espece + ".name").getString();
            if (nom != null && !nom.startsWith("cobblemon.")) return nom;
        } catch (Exception ignored) {
        }
        return espece;
    }

    /** " (246 +1 tour)" : ma vitesse après le Turbo de la fin du tour, vide sans ce talent. */
    static String texteTurbo(Pokemon p) {
        Field f = FieldTracker.construireField();
        // Vent Arrière dans son dernier tour : il sera tombé
        boolean ventArriere = FieldTracker.isTailwindJoueur() && FieldTracker.getToursTailwindJoueurRestants() != 1;
        int v = DamageCalculator.vitesseApresTurbo(p, f.getMeteo(), f.getTerrain(), ventArriere);
        return v < 0 ? "" : " (" + v + " +1 tour)";
    }

    private static int vitesseEffective(Pokemon p, boolean estJoueur) {
        Field f = FieldTracker.construireField();
        // Vent Arrière est un effet de côté : celui du camp auquel appartient p.
        boolean ventArriere = estJoueur
            ? FieldTracker.isTailwindJoueur()
            : FieldTracker.isTailwindAdversaire();
        return (int) DamageCalculator.vitesseEnCombat(p, f.getMeteo(), f.getTerrain(), ventArriere);
    }

    private com.tropimon.tropicalc.calc.Move convertirCapacite(Move coup) {
        PokemonType type = ShowdownIdMapper.type(coup.getType().getName());
        if (type == null) return null;
        String cat = coup.getDamageCategory().getName();
        com.tropimon.tropicalc.calc.Move.Categorie categorie;
        if ("physical".equalsIgnoreCase(cat)) categorie = com.tropimon.tropicalc.calc.Move.Categorie.PHYSIQUE;
        else if ("special".equalsIgnoreCase(cat)) categorie = com.tropimon.tropicalc.calc.Move.Categorie.SPECIALE;
        else categorie = com.tropimon.tropicalc.calc.Move.Categorie.STATUT;
        return com.tropimon.tropicalc.calc.Move.builder(coup.getName(), type, categorie)
            .puissance((int) coup.getPower())
            
            .poing(com.tropimon.tropicalc.calc.MoveFlags.estPoing(coup.getName()))
            .morsure(com.tropimon.tropicalc.calc.MoveFlags.estMorsure(coup.getName()))
            .build();
    }

    /**
     * Recalcule les dégâts d'une capacité en forçant sa puissance de base,
     * sans passer par puissanceEffective (DamageCalculator) - utile pour
     * Prise de Bec/Branchicrok, où on veut voir explicitement les DEUX
     * scénarios (avant/après) plutôt qu'une seule valeur déduite d'une
     * comparaison de vitesse qui pourrait ne pas se vérifier selon la
     * capacité que l'adversaire choisira réellement.
     */
    private DamageCalculator.Resultat calculerAvecPuissanceForcee(Pokemon attaquant, Pokemon defenseur,
            com.tropimon.tropicalc.calc.Move original, int puissanceForcee, Field terrain, Field.Ecrans ecrans) {
        com.tropimon.tropicalc.calc.Move copie = com.tropimon.tropicalc.calc.Move
            .builder("_forced_" + original.getNom(), original.getType(), original.getCategorie())
            .puissance(puissanceForcee)
            .precision(original.getPrecision())
            .prioritee(original.getPrioritee())
            .ratioCritique(original.getRatioCritique())
            .multiCoups(original.getCoupsMin(), original.getCoupsMax())
            .poing(original.isPoing())
            .morsure(original.isMorsure())
            .contact()
            .build();
        return DamageCalculator.calculer(attaquant, defenseur, copie, terrain, ecrans, false);
    }

    // Index : 0=mur, 1=clone, 2=soleil, 3=pluie, 4=sable, 5=neige, 6=prescience
    private static final net.minecraft.util.Identifier[] TEXTURES_ICONES = {
        net.minecraft.util.Identifier.of("tropicalc", "textures/gui/mur.png"),
        net.minecraft.util.Identifier.of("tropicalc", "textures/gui/clone.png"),
        net.minecraft.util.Identifier.of("tropicalc", "textures/gui/soleil.png"),
        net.minecraft.util.Identifier.of("tropicalc", "textures/gui/pluie.png"),
        net.minecraft.util.Identifier.of("tropicalc", "textures/gui/sable.png"),
        net.minecraft.util.Identifier.of("tropicalc", "textures/gui/neige.png"),
        net.minecraft.util.Identifier.of("tropicalc", "textures/gui/prescience.png"),
        net.minecraft.util.Identifier.of("tropicalc", "textures/gui/electrique.png"),
        net.minecraft.util.Identifier.of("tropicalc", "textures/gui/herbu.png"),
        net.minecraft.util.Identifier.of("tropicalc", "textures/gui/psychique.png"),
        net.minecraft.util.Identifier.of("tropicalc", "textures/gui/brumeux.png"),
    };

    /** Bufférise une icône (par index dans TEXTURES_ICONES) au lieu de la dessiner immédiatement. */
    private void dessinerIcone(int type, int x, int y) {
        iconesAffichage.add(new LigneIcone(type, x, y));
    }

    private void dessinerIconeMur(int x, int y) { dessinerIcone(0, x, y); }
    private void dessinerIconeClone(int x, int y) { dessinerIcone(1, x, y); }

    private com.tropimon.tropicalc.calc.Move convertirTemplate(MoveTemplate template) {
        PokemonType type = ShowdownIdMapper.type(template.getElementalType().getName());
        if (type == null) return null;
        String cat = template.getDamageCategory().getName();
        com.tropimon.tropicalc.calc.Move.Categorie categorie;
        if ("physical".equalsIgnoreCase(cat)) categorie = com.tropimon.tropicalc.calc.Move.Categorie.PHYSIQUE;
        else if ("special".equalsIgnoreCase(cat)) categorie = com.tropimon.tropicalc.calc.Move.Categorie.SPECIALE;
        else categorie = com.tropimon.tropicalc.calc.Move.Categorie.STATUT;
        return com.tropimon.tropicalc.calc.Move.builder(template.getName(), type, categorie)
            .puissance((int) template.getPower())
            
            .poing(com.tropimon.tropicalc.calc.MoveFlags.estPoing(template.getName()))
            .morsure(com.tropimon.tropicalc.calc.MoveFlags.estMorsure(template.getName()))
            .build();
    }
}
