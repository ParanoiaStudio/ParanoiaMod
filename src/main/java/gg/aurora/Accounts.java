package gg.aurora;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;
import com.mojang.authlib.exceptions.AuthenticationException;
import com.mojang.authlib.minecraft.UserApiService;
import gg.aurora.mixin.MinecraftAccessor;
import gg.aurora.ui.Icons;
import gg.aurora.ui.Toasts;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.client.multiplayer.ProfileKeyPairManager;
import net.minecraft.client.multiplayer.chat.report.ReportEnvironment;
import net.minecraft.client.multiplayer.chat.report.ReportingContext;
import net.minecraft.util.Util;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Comptes Minecraft enregistrés et changement de compte à chaud depuis le menu principal.
 * Connexion Microsoft par code (microsoft.com/link), avec l'identifiant client du launcher officiel : le jeton
 * de rafraîchissement est gardé dans config/paranoia-accounts.json, comme le fait un launcher. Le compte avec
 * lequel le jeu a été lancé reste dans la liste pour la session (son jeton ne quitte pas la mémoire).
 */
public final class Accounts {
    private Accounts() {}

    private static final String CLIENT = "00000000402b5328", SCOPE = "service::user.auth.xboxlive.com::MBI_SSL";
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("paranoia-accounts.json");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public static final class Account {
        public String uuid, name, refresh;
        /** Jeton Minecraft en mémoire (compte du lancement, ou dernier jeton obtenu). */
        transient String access;

        Account(String uuid, String name, String refresh) {
            this.uuid = uuid;
            this.name = name;
            this.refresh = refresh;
        }

        public UUID id() {
            return UUID.fromString(uuid);
        }
    }

    /** Connexion Microsoft en cours : code à saisir sur la page, état affiché, annulable. */
    public static final class Login {
        public final String code, url;
        public volatile String status = "Waiting for you to sign in…";
        public volatile boolean failed, cancelled;

        Login(String code, String url) {
            this.code = code;
            this.url = url;
        }
    }

    private static List<Account> saved;
    private static Account launch;
    /** UUID du compte en cours de changement (null = aucun). */
    public static volatile String switching;
    public static volatile Login login;
    /** Vrai pendant la demande du code, avant que la page de connexion ne soit prête. */
    public static volatile boolean starting;

    /** Comptes à montrer : le compte du lancement (s'il n'est pas enregistré) puis les comptes enregistrés. */
    public static synchronized List<Account> all() {
        load();
        Minecraft mc = Minecraft.getInstance();
        if (launch == null && mc.getUser() != null) {
            User u = mc.getUser();
            launch = new Account(u.getProfileId().toString(), u.getName(), null);
            launch.access = u.getAccessToken();
        }
        List<Account> out = new ArrayList<>();
        if (launch != null && find(launch.uuid) == null) out.add(launch);
        out.addAll(saved);
        return out;
    }

    public static boolean active(Account a) {
        User u = Minecraft.getInstance().getUser();
        return u != null && u.getProfileId().toString().equals(a.uuid);
    }

    /** Un compte qu'on peut retirer : enregistré (le compte du lancement disparaît avec la session). */
    public static boolean removable(Account a) {
        return a.refresh != null;
    }

    public static synchronized void remove(Account a) {
        load();
        saved.removeIf(s -> s.uuid.equals(a.uuid));
        save();
    }

    private static Account find(String uuid) {
        for (Account a : saved) if (a.uuid.equals(uuid)) return a;
        return null;
    }

    private static void load() {
        if (saved != null) return;
        saved = new ArrayList<>();
        try {
            if (Files.exists(FILE)) {
                List<Account> list = GSON.fromJson(Files.readString(FILE), new TypeToken<List<Account>>() {}.getType());
                if (list != null) for (Account a : list) if (a.uuid != null && a.refresh != null) saved.add(a);
            }
        } catch (Exception e) {
            Aurora.LOGGER.warn("Couldn't read {}", FILE, e);
        }
    }

    private static void save() {
        try {
            Files.writeString(FILE, GSON.toJson(saved));
        } catch (Exception e) {
            Aurora.LOGGER.warn("Couldn't save {}", FILE, e);
        }
    }

    /** Passe sur ce compte (réseau en tâche de fond, échange de session sur le fil du jeu). */
    public static void use(Account a) {
        if (switching != null || active(a)) return;
        switching = a.uuid;
        Thread.ofVirtual().name("Paranoia account switch").start(() -> {
            try {
                Session s;
                if (a.refresh != null) {
                    JsonObject msa = form("https://login.live.com/oauth20_token.srf", "client_id", CLIENT, "grant_type", "refresh_token",
                            "refresh_token", a.refresh, "scope", SCOPE);
                    if (!msa.has("access_token")) throw new Failure("Sign-in expired, add this account again");
                    s = minecraft(msa.get("access_token").getAsString());
                    synchronized (Accounts.class) {
                        if (msa.has("refresh_token")) a.refresh = msa.get("refresh_token").getAsString();
                        a.name = s.name;
                        save();
                    }
                } else {
                    s = new Session(a.uuid, a.name, a.access);
                }
                apply(s);
            } catch (Exception e) {
                fail(a.name, e);
            } finally {
                switching = null;
            }
        });
    }

    /** Ouvre une connexion Microsoft par code ; le compte est ajouté puis utilisé dès que la connexion aboutit. */
    public static void addAccount() {
        if (starting || login != null && !login.failed) return;
        login = null;
        starting = true;
        Thread.ofVirtual().name("Paranoia account login").start(() -> {
            Login l = null;
            try {
                JsonObject dc = form("https://login.live.com/oauth20_connect.srf", "client_id", CLIENT, "scope", SCOPE, "response_type", "device_code");
                if (!dc.has("device_code")) throw new Failure("Microsoft didn't answer, try again");
                l = new Login(dc.get("user_code").getAsString(), dc.get("verification_uri").getAsString());
                login = l;
                starting = false;
                long interval = dc.has("interval") ? dc.get("interval").getAsLong() : 5;
                long until = System.currentTimeMillis() + (dc.has("expires_in") ? dc.get("expires_in").getAsLong() : 900) * 1000;
                JsonObject tok;
                while (true) {
                    Thread.sleep(interval * 1000);
                    if (l.cancelled) return;
                    if (System.currentTimeMillis() > until) throw new Failure("The code expired, try again");
                    tok = form("https://login.live.com/oauth20_token.srf", "client_id", CLIENT, "grant_type",
                            "urn:ietf:params:oauth:grant-type:device_code", "device_code", dc.get("device_code").getAsString());
                    if (tok.has("access_token")) break;
                    String err = tok.has("error") ? tok.get("error").getAsString() : "";
                    if (err.equals("slow_down")) interval += 5;
                    else if (!err.equals("authorization_pending")) throw new Failure(err.equals("access_denied") ? "Sign-in was cancelled" : "Sign-in failed, try again");
                }
                if (l.cancelled) return;
                l.status = "Signing in to Minecraft…";
                Session s = minecraft(tok.get("access_token").getAsString());
                synchronized (Accounts.class) {
                    load();
                    Account a = find(s.uuid);
                    if (a == null) saved.add(a = new Account(s.uuid, s.name, null));
                    a.name = s.name;
                    a.refresh = tok.get("refresh_token").getAsString();
                    save();
                }
                if (l.cancelled) return;
                if (!s.uuid.equals(Minecraft.getInstance().getUser().getProfileId().toString())) apply(s);
                login = null;
            } catch (Exception e) {
                starting = false;
                if (l == null) {
                    l = new Login("", "");
                    login = l;
                }
                l.failed = true;
                l.status = message(e);
            }
        });
    }

    public static void cancelLogin() {
        Login l = login;
        if (l != null) l.cancelled = true;
        login = null;
    }

    private record Session(String uuid, String name, String token) {}

    private static final class Failure extends Exception {
        Failure(String msg) {
            super(msg);
        }
    }

    private static String message(Exception e) {
        return e instanceof Failure ? e.getMessage() : "Couldn't reach Microsoft, check your connection";
    }

    private static void fail(String name, Exception e) {
        if (!(e instanceof Failure)) Aurora.LOGGER.warn("Account switch to {} failed", name, e);
        Toasts.push(Icons.INFO, "Couldn't switch to " + name, message(e), true);
    }

    /** Jeton Microsoft → Xbox Live → XSTS → jeton et profil Minecraft. */
    private static Session minecraft(String msa) throws Exception {
        JsonObject xbl = null;
        for (String prefix : new String[]{"t=", "d="}) {
            JsonObject props = new JsonObject();
            props.addProperty("AuthMethod", "RPS");
            props.addProperty("SiteName", "user.auth.xboxlive.com");
            props.addProperty("RpsTicket", prefix + msa);
            JsonObject body = new JsonObject();
            body.add("Properties", props);
            body.addProperty("RelyingParty", "http://auth.xboxlive.com");
            body.addProperty("TokenType", "JWT");
            var r = json("https://user.auth.xboxlive.com/user/authenticate", body, null);
            if (r.code == 200) {
                xbl = r.body;
                break;
            }
        }
        if (xbl == null) throw new Failure("Xbox Live refused the sign-in");
        String uhs = xbl.getAsJsonObject("DisplayClaims").getAsJsonArray("xui").get(0).getAsJsonObject().get("uhs").getAsString();

        JsonObject props = new JsonObject();
        props.addProperty("SandboxId", "RETAIL");
        JsonArray tokens = new JsonArray();
        tokens.add(xbl.get("Token").getAsString());
        props.add("UserTokens", tokens);
        JsonObject body = new JsonObject();
        body.add("Properties", props);
        body.addProperty("RelyingParty", "rp://api.minecraftservices.com/");
        body.addProperty("TokenType", "JWT");
        var xsts = json("https://xsts.auth.xboxlive.com/xsts/authorize", body, null);
        if (xsts.code != 200) {
            long err = xsts.body != null && xsts.body.has("XErr") ? xsts.body.get("XErr").getAsLong() : 0;
            throw new Failure(err == 2148916233L ? "This Microsoft account has no Xbox profile yet"
                    : err == 2148916238L ? "This account is a child account, an adult must add it to a family"
                    : "Xbox Live refused the sign-in");
        }

        JsonObject mcBody = new JsonObject();
        mcBody.addProperty("identityToken", "XBL3.0 x=" + uhs + ";" + xsts.body.get("Token").getAsString());
        var mc = json("https://api.minecraftservices.com/authentication/login_with_xbox", mcBody, null);
        if (mc.code != 200 || !mc.body.has("access_token")) throw new Failure("Minecraft refused the sign-in");
        String token = mc.body.get("access_token").getAsString();

        var prof = json("https://api.minecraftservices.com/minecraft/profile", null, token);
        if (prof.code == 404) throw new Failure("This account doesn't own Minecraft Java Edition");
        if (prof.code != 200) throw new Failure("Couldn't read the Minecraft profile");
        String raw = prof.body.get("id").getAsString();
        String uuid = raw.length() == 32 ? raw.replaceFirst("(\\w{8})(\\w{4})(\\w{4})(\\w{4})(\\w{12})", "$1-$2-$3-$4-$5") : raw;
        return new Session(uuid, prof.body.get("name").getAsString(), token);
    }

    /**
     * Remplace la session du jeu : utilisateur, services liés au jeton (propriétés, clés de chat signé,
     * signalements, liste sociale) et profil. Le profil est lu avant l'échange pour ne pas figer l'écran.
     */
    private static void apply(Session s) {
        Minecraft mc = Minecraft.getInstance();
        UUID id = UUID.fromString(s.uuid);
        var profile = mc.services().sessionService().fetchProfile(id, true);
        mc.execute(() -> {
            User user = new User(s.name, id, s.token, Optional.empty(), Optional.empty());
            //? if >=26.3 {
            /*UserApiService api = com.mojang.authlib.services.MinecraftServicesDiscoveryService.create(mc.getProxy(), true).createUserApiService(s.token);
            *///?} else {
            UserApiService api = new com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService(mc.getProxy()).createUserApiService(s.token);
            //?}
            MinecraftAccessor acc = (MinecraftAccessor) mc;
            acc.aurora$setUser(user);
            acc.aurora$setUserApiService(api);
            acc.aurora$setProfileFuture(CompletableFuture.completedFuture(profile));
            acc.aurora$setUserPropertiesFuture(CompletableFuture.supplyAsync(() -> {
                try {
                    return api.fetchProperties();
                } catch (AuthenticationException e) {
                    return UserApiService.OFFLINE_PROPERTIES;
                }
            }, Util.nonCriticalIoPool()));
            acc.aurora$setProfileKeyPairManager(ProfileKeyPairManager.create(api, user, mc.gameDirectory.toPath()));
            acc.aurora$setReportingContext(ReportingContext.create(ReportEnvironment.local(), api));
            //? if <26.2 {
            acc.aurora$setPlayerSocialManager(new net.minecraft.client.gui.screens.social.PlayerSocialManager(mc, api));
            //?}
            Settings.socialToken = "";
            Friends.myId = null;
            Toasts.push(Icons.CHECK, "Playing as " + s.name, null, false);
        });
    }

    private record Res(int code, JsonObject body) {}

    private static JsonObject form(String url, String... kv) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < kv.length; i += 2) {
            if (!sb.isEmpty()) sb.append('&');
            sb.append(kv[i]).append('=').append(URLEncoder.encode(kv[i + 1], StandardCharsets.UTF_8));
        }
        HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(sb.toString())).build(),
                HttpResponse.BodyHandlers.ofString());
        JsonObject o = parse(r.body());
        return o != null ? o : new JsonObject();
    }

    private static Res json(String url, JsonObject body, String bearer) throws Exception {
        var b = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15)).header("Accept", "application/json");
        if (bearer != null) b.header("Authorization", "Bearer " + bearer);
        if (body != null) b.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body.toString()));
        else b.GET();
        HttpResponse<String> r = HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return new Res(r.statusCode(), parse(r.body()));
    }

    private static JsonObject parse(String s) {
        try {
            return s == null || s.isBlank() ? null : GSON.fromJson(s, JsonObject.class);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
