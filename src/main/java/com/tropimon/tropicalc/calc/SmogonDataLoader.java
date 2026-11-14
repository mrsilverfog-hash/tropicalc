package com.tropimon.tropicalc.calc;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.tropimon.tropicalc.TropiCalcClient;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;

public final class SmogonDataLoader {

    private SmogonDataLoader() {
    }

    public record ParsedSpread(String natureShowdownId, int hpEv, int atkEv, int defEv,
                                int spaEv, int spdEv, int speEv, double poids) {
    }

    public record SmogonPokemonData(
        List<String> topItemsShowdownId,
        List<String> topAbilitiesShowdownId,
        List<ParsedSpread> topSpreads,
        List<String> topMovesShowdownId,
        double topItemUsageFraction   // part de l'objet n°1 sur le total (0.0 à 1.0)
    ) {
    }

    private static final Map<String, SmogonPokemonData> DONNEES = new HashMap<>();
    private static volatile boolean charge = false;
    private static volatile boolean erreur = false;

    /**
     * Données complémentaires (National Dex Ubers) : couvre les légendaires,
     * fabuleux et espèces bannies de gen9nationaldex/gen9ou (ex: Dracovish,
     * Dragapult) - ces espèces ont ZÉRO usage dans les deux premiers formats
     * puisqu'elles n'y sont pas jouables du tout, mais National Dex Ubers
     * autorise tout, donc de VRAIES données Smogon existent là plutôt que de
     * deviner des sets manuels un par un pour chaque espèce concernée.
     */
    private static final Map<String, SmogonPokemonData> DONNEES_UBERS = new HashMap<>();

    // Répartition COMPLÈTE des objets par espèce (fraction 0-1), une table par
    // format chargé (même priorité que getDonnees : OU puis Ubers).
    private static final Map<Map<String, SmogonPokemonData>, Map<String, Map<String, Double>>> USAGE_OBJETS =
        new IdentityHashMap<>();

    // Répartition COMPLÈTE des réglages de vitesse (nature + EV Vitesse) par
    // espèce, regroupés : clé "nature/EV", valeur = fraction 0-1.
    private static final Map<Map<String, SmogonPokemonData>, Map<String, Map<String, Double>>> USAGE_VITESSE =
        new IdentityHashMap<>();

    /** Réglages de vitesse joués par cette espèce ("nature/EV" -> fraction), ou null si inconnue. */
    public static Map<String, Double> reglagesVitesse(String especeShowdownId) {
        String id = normaliser(especeShowdownId);
        synchronized (USAGE_OBJETS) {
            if (charge && DONNEES.containsKey(id)) {
                Map<String, Map<String, Double>> u = USAGE_VITESSE.get(DONNEES);
                if (u != null && u.get(id) != null) return u.get(id);
            }
            if (chargeUbers && DONNEES_UBERS.containsKey(id)) {
                Map<String, Map<String, Double>> u = USAGE_VITESSE.get(DONNEES_UBERS);
                if (u != null) return u.get(id);
            }
        }
        return null;
    }

    /** Part d'un objet chez cette espèce selon Smogon, ou -1 si l'espèce est inconnue. */
    public static double fractionObjet(String especeShowdownId, String objetShowdownId) {
        String id = normaliser(especeShowdownId);
        Map<String, Double> parObjet = null;
        synchronized (USAGE_OBJETS) {
            if (charge && DONNEES.containsKey(id)) {
                Map<String, Map<String, Double>> u = USAGE_OBJETS.get(DONNEES);
                if (u != null) parObjet = u.get(id);
            }
            if (parObjet == null && chargeUbers && DONNEES_UBERS.containsKey(id)) {
                Map<String, Map<String, Double>> u = USAGE_OBJETS.get(DONNEES_UBERS);
                if (u != null) parObjet = u.get(id);
            }
        }
        if (parObjet == null) return -1;
        return parObjet.getOrDefault(normaliser(objetShowdownId), 0.0);
    }
    private static volatile boolean chargeUbers = false;

    // --- Combat double : sets VGC (niveau 50) puis Doubles OU ---
    // Les sets de simple ne collent pas au double (Bekipan de simple tout en
    // Défense : AtqSpé 115 au lieu de ~147, Ball'Météo et Vent Violent
    // prévus 30 % trop bas, logs du 28/10).
    private static final Map<String, SmogonPokemonData> DONNEES_VGC = new HashMap<>();
    private static final Map<String, SmogonPokemonData> DONNEES_DOUBLES_OU = new HashMap<>();
    private static volatile boolean chargeVgc = false, chargeDoublesOu = false;
    private static volatile boolean modeDouble = false;

    /** Appelé à chaque image : vrai pendant un combat double. */
    public static void setModeDouble(boolean v) {
        modeDouble = v;
    }

    /**
     * Fichiers VGC des mois récents (le nom change à chaque règlement :
     * gen9vgc2024regg, gen9vgc2026regf...), trouvés dans la liste du dossier.
     */
    private static String[] urlsVgc() {
        List<String> urls = new ArrayList<>();
        java.time.YearMonth maintenant = java.time.YearMonth.now(java.time.ZoneOffset.UTC);
        java.util.regex.Pattern p = java.util.regex.Pattern.compile("gen9vgc[0-9a-z]+-0\\.json");
        for (int i = 1; i <= 3 && urls.isEmpty(); i++) {
            java.time.YearMonth mois = maintenant.minusMonths(i);
            String dossier = String.format("https://www.smogon.com/stats/%04d-%02d/chaos/", mois.getYear(), mois.getMonthValue());
            try {
                HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
                HttpRequest req = HttpRequest.newBuilder().uri(URI.create(dossier)).timeout(Duration.ofSeconds(30))
                    .header("User-Agent", "TropiCalc/1.0 Cobblemon-Fabric-Mod").GET().build();
                HttpResponse<String> resp = client.send(req, HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() != 200) continue;
                java.util.TreeSet<String> noms = new java.util.TreeSet<>(java.util.Comparator.reverseOrder());
                java.util.regex.Matcher m = p.matcher(resp.body());
                while (m.find()) noms.add(m.group());
                for (String n : noms) urls.add(dossier + n);
            } catch (Exception e) {
                TropiCalcClient.LOGGER.warn("[TropiCalc] Liste VGC indisponible ({}) : {}", dossier, e.getMessage());
            }
        }
        return urls.toArray(new String[0]);
    }

    /**
     * URLs calculées dynamiquement sur les mois RÉCENTS, jamais codées en dur.
     * Une liste de dates fixes périme d'elle-même chaque mois — c'était le cas
     * ici : figée à "2025-12" pendant que Smogon publiait déjà jusqu'en 2026-06+,
     * l'estimation Smogon tournait potentiellement à vide ou sur une méta
     * obsolète depuis des mois sans que rien ne le signale.
     * Smogon publie le mois M vers le 1er du mois M+1 : on essaie d'abord le
     * mois précédent (le plus susceptible d'être déjà publié et stable), puis
     * on remonte jusqu'à 4 mois en arrière.
     */
    private static String[] construireUrlsEssai(String... formats) {
        java.time.YearMonth maintenant = java.time.YearMonth.now(java.time.ZoneOffset.UTC);
        List<String> urls = new ArrayList<>();
        for (String format : formats) {
            for (int i = 1; i <= 4; i++) {
                java.time.YearMonth mois = maintenant.minusMonths(i);
                urls.add(String.format("https://www.smogon.com/stats/%04d-%02d/chaos/%s-0.json",
                    mois.getYear(), mois.getMonthValue(), format));
            }
        }
        return urls.toArray(new String[0]);
    }

    private static final String[] URLS_ESSAI = construireUrlsEssai("gen9nationaldex", "gen9ou");

    /**
     * gen9nationaldexubers : autorise TOUS les Pokémon de toutes générations
     * sans restriction de tier, contrairement aux deux formats ci-dessus qui
     * excluent les espèces bannies (Dracovish, Dragapult...). Chargé en
     * complément, jamais à la place - la source principale reste prioritaire
     * pour toute espèce présente dans les deux.
     */
    private static final String[] URLS_ESSAI_UBERS = construireUrlsEssai("gen9nationaldexubers");

    public static void charger() {
        Thread t = new Thread(() -> {
            boolean succesPrincipal = essayerCharger(URLS_ESSAI, DONNEES);
            charge = succesPrincipal;
            chargeUbers = essayerCharger(URLS_ESSAI_UBERS, DONNEES_UBERS);
            chargeVgc = essayerCharger(urlsVgc(), DONNEES_VGC);
            chargeDoublesOu = essayerCharger(construireUrlsEssai("gen9doublesou"), DONNEES_DOUBLES_OU);
            if (!succesPrincipal) {
                erreur = true;
                TropiCalcClient.LOGGER.warn("[TropiCalc] Impossible de charger les sets Smogon.");
            }
        }, "TropiCalc-SmogonLoader");
        t.setDaemon(true);
        t.start();
    }

    /** Essaie chaque URL dans l'ordre, retourne true dès qu'une réussit. */
    private static boolean essayerCharger(String[] urls, Map<String, SmogonPokemonData> cible) {
        for (String url : urls) {
            try {
                TropiCalcClient.LOGGER.info("[TropiCalc] Chargement sets Smogon : {}", url);
                HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(15))
                    .build();
                HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(60))
                    .header("User-Agent", "TropiCalc/1.0 Cobblemon-Fabric-Mod")
                    .header("Accept", "application/json")
                    .GET()
                    .build();
                HttpResponse<String> resp = client.send(req, HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() != 200) {
                    TropiCalcClient.LOGGER.warn("[TropiCalc] HTTP {} pour {}", resp.statusCode(), url);
                    continue;
                }
                parser(resp.body(), cible);
                TropiCalcClient.LOGGER.info("[TropiCalc] Sets Smogon chargés : {} Pokémon ({})", cible.size(), url);
                return true;
            } catch (Exception e) {
                TropiCalcClient.LOGGER.warn("[TropiCalc] Échec chargement {} : {}", url, e.getMessage());
            }
        }
        return false;
    }

    private static void parser(String json, Map<String, SmogonPokemonData> cible) {
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        JsonObject data = root.getAsJsonObject("data");
        if (data == null) return;
        cible.clear();
        Map<String, Map<String, Double>> usages = new HashMap<>();
        Map<String, Map<String, Double>> vitesses = new HashMap<>();
        for (Map.Entry<String, JsonElement> entree : data.entrySet()) {
            String nomPokemon = normaliser(entree.getKey());
            JsonObject pkData = entree.getValue().getAsJsonObject();
            List<String> topItems = extraireTop(pkData.getAsJsonObject("Items"), 5);
            List<String> topAbilities = extraireTop(pkData.getAsJsonObject("Abilities"), 5);
            List<ParsedSpread> topSpreads = extraireSpreads(pkData.getAsJsonObject("Spreads"), 10);
            List<String> topMoves = extraireTop(pkData.getAsJsonObject("Moves"), 5);
            double topItemFraction = fractionDuTop(pkData.getAsJsonObject("Items"));
            cible.put(nomPokemon, new SmogonPokemonData(topItems, topAbilities, topSpreads, topMoves, topItemFraction));
            JsonObject items = pkData.getAsJsonObject("Items");
            if (items != null) {
                double total = 0;
                Map<String, Double> brut = new HashMap<>();
                for (Map.Entry<String, JsonElement> e : items.entrySet()) {
                    String nom = normaliser(e.getKey());
                    if (nom.isEmpty() || nom.equals("noitem") || nom.equals("nothing")) continue;
                    double poids = e.getValue().getAsDouble();
                    total += poids;
                    brut.merge(nom, poids, Double::sum);
                }
                if (total > 0) {
                    final double t = total;
                    brut.replaceAll((k, v) -> v / t);
                    usages.put(nomPokemon, brut);
                }
            }
            JsonObject spreads = pkData.getAsJsonObject("Spreads");
            if (spreads != null) {
                double total = 0;
                Map<String, Double> parReglage = new HashMap<>();
                for (Map.Entry<String, JsonElement> e : spreads.entrySet()) {
                    ParsedSpread s = parserSpread(e.getKey(), e.getValue().getAsDouble());
                    if (s == null) continue;
                    total += s.poids();
                    parReglage.merge(s.natureShowdownId() + "/" + s.speEv(), s.poids(), Double::sum);
                }
                if (total > 0) {
                    final double t = total;
                    parReglage.replaceAll((k, v) -> v / t);
                    vitesses.put(nomPokemon, parReglage);
                }
            }
        }
        synchronized (USAGE_OBJETS) {
            USAGE_OBJETS.put(cible, usages);
            USAGE_VITESSE.put(cible, vitesses);
        }
    }

    private static List<String> extraireTop(JsonObject obj, int n) {
        if (obj == null) return List.of();
        List<Map.Entry<String, Double>> entrees = new ArrayList<>();
        for (Map.Entry<String, JsonElement> e : obj.entrySet()) {
            String nom = normaliser(e.getKey());
            if (nom.isEmpty() || nom.equals("noitem") || nom.equals("nothing")) continue;
            entrees.add(Map.entry(nom, e.getValue().getAsDouble()));
        }
        entrees.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
        List<String> resultat = new ArrayList<>();
        for (int i = 0; i < Math.min(n, entrees.size()); i++) resultat.add(entrees.get(i).getKey());
        return resultat;
    }

    /** Part (0.0 à 1.0) que représente l'entrée n°1 sur le poids total (hors "aucun objet"). */
    private static double fractionDuTop(JsonObject obj) {
        if (obj == null) return 0.0;
        double total = 0.0;
        double max = 0.0;
        for (Map.Entry<String, JsonElement> e : obj.entrySet()) {
            String nom = normaliser(e.getKey());
            if (nom.isEmpty() || nom.equals("noitem") || nom.equals("nothing")) continue;
            double poids = e.getValue().getAsDouble();
            total += poids;
            if (poids > max) max = poids;
        }
        return total <= 0 ? 0.0 : max / total;
    }

    private static List<ParsedSpread> extraireSpreads(JsonObject obj, int n) {
        if (obj == null) return List.of();
        List<Map.Entry<String, Double>> entrees = new ArrayList<>();
        for (Map.Entry<String, JsonElement> e : obj.entrySet()) {
            entrees.add(Map.entry(e.getKey(), e.getValue().getAsDouble()));
        }
        entrees.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
        List<ParsedSpread> resultat = new ArrayList<>();
        for (int i = 0; i < Math.min(n, entrees.size()); i++) {
            ParsedSpread s = parserSpread(entrees.get(i).getKey(), entrees.get(i).getValue());
            if (s != null) resultat.add(s);
        }
        return resultat;
    }

    private static ParsedSpread parserSpread(String spread, double poids) {
        try {
            String[] parties = spread.split(":");
            if (parties.length != 2) return null;
            String nature = normaliser(parties[0]);
            String[] evs = parties[1].split("/");
            if (evs.length != 6) return null;
            return new ParsedSpread(nature,
                Integer.parseInt(evs[0].trim()), Integer.parseInt(evs[1].trim()),
                Integer.parseInt(evs[2].trim()), Integer.parseInt(evs[3].trim()),
                Integer.parseInt(evs[4].trim()), Integer.parseInt(evs[5].trim()), poids);
        } catch (Exception e) {
            return null;
        }
    }

    private static String normaliser(String s) {
        return s.toLowerCase().replaceAll("[^a-z0-9]", "");
    }

    /**
     * Sets manuels pour les espèces absentes des données Smogon (bannies
     * des formats consultés - gen9nationaldex/gen9ou - mais rencontrables
     * en jeu sur des formats plus permissifs). Vérifié avant recherche
     * dans les données Smogon chargées : à défaut, aucune capacité/objet/
     * talent estimé ne serait jamais affiché pour ces espèces avant
     * qu'elles n'aient réellement agi en combat.
     */
    private static final Map<String, SmogonPokemonData> FALLBACKS_MANUELS = Map.of(
        "dracovish", new SmogonPokemonData(
            List.of("choicescarf"),
            List.of("strongjaw"),
            List.of(new ParsedSpread("adamant", 4, 252, 0, 0, 0, 252, 1.0)),
            List.of("fishiousrend", "crunch", "psychicfangs", "outrage"),
            1.0
        ),
        "dragapult", new SmogonPokemonData(
            List.of("choicespecs", "lifeorb"),
            List.of("infiltrator"),
            List.of(
                new ParsedSpread("timid", 0, 0, 0, 252, 4, 252, 1.0),
                new ParsedSpread("adamant", 0, 252, 0, 0, 4, 252, 0.5)
            ),
            List.of("dracometeor", "shadowball", "flamethrower", "uturn",
                    "dragondance", "dragondarts", "phantomforce", "suckerpunch"),
            0.6
        )
    );

    /**
     * Capacités garanties en complément des données Smogon réelles (pas un
     * remplacement) - pour des capacités notables qui pourraient ne pas
     * apparaître dans le top 5 Smogon d'un mois donné selon les tendances
     * du méta, mais restent des options importantes à afficher.
     */
    private static final Map<String, List<String>> MOVES_GARANTIS = Map.of(
        "kingambit", List.of("suckerpunch", "kowtowcleave", "ironhead", "uturn")
    );

    // Forme vue en combat (Samurott de Hisui...) : espèce -> id Showdown de
    // la forme ("samurott" -> "samurotthisui"). Sans ça, le set, le talent et
    // les capacités étaient ceux de la forme de base (Torrent au lieu de
    // Tranchant : Lame Ointe prévue à 15 % pour 25 % réels, logs du 22/10).
    private static final Map<String, String> FORMES = new java.util.concurrent.ConcurrentHashMap<>();

    public static void noterForme(String espece, String formeShowdownId) {
        if (espece == null || formeShowdownId == null) return;
        FORMES.put(normaliser(espece), normaliser(formeShowdownId));
    }

    public static void oublierFormes() {
        FORMES.clear();
    }

    public static SmogonPokemonData getDonnees(String especeShowdownId) {
        String id = normaliser(especeShowdownId);
        String forme = FORMES.get(id);
        if (forme != null && !forme.equals(id)) {
            SmogonPokemonData f = getDonneesId(forme);
            if (f != null) return f;
        }
        return getDonneesId(id);
    }

    private static SmogonPokemonData getDonneesId(String id) {
        if (modeDouble) {
            SmogonPokemonData d = chargeVgc ? DONNEES_VGC.get(id) : null;
            if (d == null && chargeDoublesOu) d = DONNEES_DOUBLES_OU.get(id);
            if (d != null && !d.topSpreads().isEmpty()) return d;
        }
        SmogonPokemonData base = null;
        if (charge) base = DONNEES.get(id);
        if (base == null && chargeUbers) base = DONNEES_UBERS.get(id);
        if (base == null) base = FALLBACKS_MANUELS.get(id);

        List<String> garanties = MOVES_GARANTIS.get(id);
        if (garanties == null) return base;
        if (base == null) {
            // Aucune donnée Smogon du tout : les capacités garanties suffisent
            // à afficher quelque chose plutôt que rien.
            return new SmogonPokemonData(List.of(), List.of(), List.of(), garanties, 0.0);
        }

        List<String> movesFusionnes = new ArrayList<>(garanties);
        for (String m : base.topMovesShowdownId()) {
            if (!movesFusionnes.contains(m)) movesFusionnes.add(m);
        }
        return new SmogonPokemonData(base.topItemsShowdownId(), base.topAbilitiesShowdownId(),
            base.topSpreads(), movesFusionnes, base.topItemUsageFraction());
    }

    public static boolean estCharge() { return charge; }
    public static boolean aErreur() { return erreur; }
}
