package gg.aurora.cosmetic;

import com.mojang.authlib.GameProfile;
import gg.aurora.Capes;
import gg.aurora.Settings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.ClientMannequin;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.LevelRenderState;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Familier « Mini skin » : une petite version du skin d'un pseudo au choix, qui marche à côté du joueur.
 * C'est un vrai modèle de joueur vanilla (entité Mannequin jamais ajoutée au monde : ni collision, ni clic,
 * invisible pour les autres mods), donc armure, objets en main, cape et cosmétiques sont dessinés par le
 * rendu normal du jeu. Tête agrandie par {@code MiniHeadMixin}.
 */
public final class MiniSkinPet {
    private MiniSkinPet() {}

    /** Les ids des minis sont tous sous cette valeur (les entités du jeu ont des ids positifs). */
    public static final int ID_BASE = -7000;
    private static final float HEAD_OTHERS = 1.3f, SIZE_OTHERS = 0.4f;

    private static final Object PENDING = new Object(), MISSING = new Object();
    /** pseudo (minuscules) -> PlayerSkin, PENDING ou MISSING. */
    private static final Map<String, Object> SKINS = new ConcurrentHashMap<>();
    /** id du joueur -> son mini. */
    private static final Map<Integer, Mini> MINIS = new HashMap<>();
    /** id de l'entité mini -> mini (lu par la couche cosmétiques et le modèle). */
    private static final Map<Integer, Mini> BY_ID = new HashMap<>();
    private static int nextId = ID_BASE;
    private static long last = System.nanoTime(), frame;
    private static Mini preview;

    public static final class Mini {
        final Body body;
        Player owner;
        boolean mine;
        /** Chemin réellement suivi par le propriétaire (le plus récent à la fin). */
        final ArrayDeque<Pt> trail = new ArrayDeque<>();
        boolean init;
        /** Position du propriétaire à l'image précédente (détection des téléportations). */
        double lpx, lpy, lpz;
        /** Abscisse du mini sur le chemin (même odomètre que {@link Pt#s}) et sa vitesse le long du chemin. */
        double ms, speed;
        /** Écart qui s'efface en douceur après un raccourci (le mini glisse au lieu de se téléporter). */
        double ox, oy, oz;
        /** Position et vitesse affichées (blocs, blocs/s). */
        double x, y, z, vx, vy, vz;
        float yaw, pitch, phase, swim, flyTime, seatDy, sitDy, size = SIZE_OTHERS;
        int flags;
        long seen;
        PlayerSkin skin = DefaultPlayerSkin.getDefaultSkin(), skinBase;
        String capeKey, equipKey;
        float head = HEAD_OTHERS;

        Mini(Level level) {
            body = new Body(level, this);
            body.setId(--nextId);
            BY_ID.put(body.getId(), this);
        }

        public Player owner() {
            return owner;
        }

        public ClientMannequin entity() {
            return body;
        }

        /** Réglages publiés par le propriétaire (autres joueurs du mod), null pour le mien ou si inconnu. */
        gg.aurora.nametag.NametagSync.Mini remote;

        /** Cosmétique porté par ce mini : mes réglages pour le mien, ceux publiés par son propriétaire sinon. */
        public Cosmetics.Item cosmetic(Cosmetics.Type t) {
            if (!Cosmetics.shown(t)) return null;
            String id;
            if (mine) id = switch (t) {
                case WINGS -> Settings.miniWings;
                case HALO -> Settings.miniHalo;
                case BACK -> Settings.miniBack;
                default -> "";
            };
            else if (remote != null) id = switch (t) {
                case WINGS -> remote.wings();
                case HALO -> remote.halo();
                case BACK -> remote.back();
                default -> "";
            };
            else return null;
            return id == null || id.isEmpty() ? null : Cosmetics.find(t, id);
        }
    }

    /** Modèle joueur vanilla, hors du monde. */
    static final class Body extends ClientMannequin {
        private final Mini mini;

        Body(Level level, Mini mini) {
            super(level, Minecraft.getInstance().playerSkinRenderCache());
            this.mini = mini;
        }

        @Override
        public PlayerSkin getSkin() {
            return mini.skin;
        }

        @Override
        public Component belowNameDisplay() {
            return null;
        }

        @Override
        public boolean isPickable() {
            return false;
        }
    }

    public static Mini byId(int id) {
        return id < ID_BASE ? BY_ID.get(id) : null;
    }

    /** Agrandissement de la tête pour cet état de rendu (1 = joueur normal). */
    public static float headScale(int id) {
        if (id >= ID_BASE) return 1f;
        Mini m = BY_ID.get(id);
        return m == null ? 1f : m.head;
    }

    static PlayerSkin skin(Player owner, String name) {
        if (owner instanceof AbstractClientPlayer acp && name.equalsIgnoreCase(owner.getGameProfile().name())) return acp.getSkin();
        String key = name.toLowerCase(Locale.ROOT);
        Object v = SKINS.get(key);
        if (v instanceof PlayerSkin s) return s;
        if (v == null && SKINS.size() < 64) {
            SKINS.put(key, PENDING);
            fetch(key);
        }
        return DefaultPlayerSkin.getDefaultSkin();
    }

    /** Pseudo -> profil Mojang -> textures -> skin, hors du thread de rendu. Une seule tentative par pseudo. */
    private static void fetch(String name) {
        CompletableFuture.runAsync(() -> {
            Minecraft mc = Minecraft.getInstance();
            try {
                var found = mc.services().profileResolver().fetchByName(name);
                if (found.isEmpty()) {
                    gg.aurora.AuroraClient.LOGGER.info("Mini skin : pseudo introuvable « {} »", name);
                    SKINS.put(name, MISSING);
                    return;
                }
                var full = mc.services().sessionService().fetchProfile(found.get().id(), false);
                GameProfile gp = full != null ? full.profile() : found.get();
                mc.getSkinManager().get(gp).whenComplete((o, err) -> {
                    boolean ok = err == null && o != null && o.isPresent();
                    if (!ok) gg.aurora.AuroraClient.LOGGER.warn("Mini skin : pas de skin pour « {} » ({})", name, err == null ? "vide" : err.toString());
                    else gg.aurora.AuroraClient.LOGGER.info("Mini skin : skin de « {} » chargé", name);
                    SKINS.put(name, ok ? o.get() : MISSING);
                });
            } catch (Exception e) {
                gg.aurora.AuroraClient.LOGGER.warn("Mini skin : skin de « {} » indisponible ({})", name, e.toString());
                SKINS.put(name, MISSING);
            }
        }, net.minecraft.util.Util.backgroundExecutor());
    }

    /** Dev : lance la recherche du skin à l'avance. */
    public static void prefetch(String name) {
        String key = name.toLowerCase(Locale.ROOT);
        if (SKINS.putIfAbsent(key, PENDING) == null) fetch(key);
    }

    /** Le pseudo demandé n'existe pas (ou son skin est indisponible). */
    public static boolean missing(String name) {
        return SKINS.get(name.toLowerCase(Locale.ROOT)) == MISSING;
    }

    private static ItemStack stack(String id) {
        if (id == null || id.isBlank()) return ItemStack.EMPTY;
        Identifier key = Identifier.tryParse(id);
        return key == null ? ItemStack.EMPTY : BuiltInRegistries.ITEM.getOptional(key).map(ItemStack::new).orElse(ItemStack.EMPTY);
    }

    /** Skin, cape, taille, tête et équipement : recalculés seulement quand un réglage change. */
    private static void sync(Mini m, Player owner) {
        Minecraft mc = Minecraft.getInstance();
        m.owner = owner;
        m.mine = owner == mc.player;
        PlayerSkin base = skin(owner, Cosmetics.miniSkinName(owner));
        var pr = m.mine ? null : gg.aurora.nametag.NametagSync.profile(owner.getUUID());
        String capeKey = !Settings.showCapes ? "" : m.mine ? Settings.miniCape : pr != null && pr.mini() != null && pr.mini().cape() != null ? pr.mini().cape() : "";
        Capes.Cape cape = capeKey.isEmpty() ? null : Capes.free(capeKey);
        if (cape == null || !cape.ready()) capeKey = "";
        if (base != m.skinBase || !capeKey.equals(m.capeKey)) {
            m.skinBase = base;
            m.capeKey = capeKey;
            m.skin = new PlayerSkin(base.body(), capeKey.isEmpty() ? null : cape.asset(), null, base.model(), base.secure());
        }
        // autres joueurs : réglages publiés dans leur profil (taille, tête, équipement), sinon valeurs par défaut
        var prof = m.mine ? null : gg.aurora.nametag.NametagSync.profile(owner.getUUID());
        m.remote = prof == null ? null : prof.mini();
        var r = m.remote;
        m.head = m.mine ? (float) Settings.miniHead : r != null ? r.head() : HEAD_OTHERS;
        float size = m.mine ? (float) Settings.miniSize : r != null ? r.size() : SIZE_OTHERS;
        m.size = size;
        String helmet = m.mine ? Settings.miniHelmet : r != null ? r.helmet() : "", chest = m.mine ? Settings.miniChest : r != null ? r.chest() : "",
                legs = m.mine ? Settings.miniLegs : r != null ? r.legs() : "", boots = m.mine ? Settings.miniBoots : r != null ? r.boots() : "",
                main = m.mine ? Settings.miniMain : r != null ? r.main() : "", off = m.mine ? Settings.miniOff : r != null ? r.off() : "";
        String key = size + "|" + helmet + "|" + chest + "|" + legs + "|" + boots + "|" + main + "|" + off;
        if (key.equals(m.equipKey)) return;
        m.equipKey = key;
        var scale = m.body.getAttribute(Attributes.SCALE);
        if (scale != null) scale.setBaseValue(size);
        m.body.setItemSlot(EquipmentSlot.HEAD, stack(helmet));
        m.body.setItemSlot(EquipmentSlot.CHEST, stack(chest));
        m.body.setItemSlot(EquipmentSlot.LEGS, stack(legs));
        m.body.setItemSlot(EquipmentSlot.FEET, stack(boots));
        m.body.setItemSlot(EquipmentSlot.MAINHAND, stack(main));
        m.body.setItemSlot(EquipmentSlot.OFFHAND, stack(off));
    }

    private static void drop(Mini m) {
        BY_ID.remove(m.body.getId());
    }

    /** Chaque tick : physique de la cape des minis. */
    public static void tick(Minecraft mc) {
        if (mc.level == null) {
            if (!MINIS.isEmpty() || preview != null) {
                MINIS.clear();
                BY_ID.clear();
                preview = null;
            }
            return;
        }
        for (Mini m : MINIS.values()) {
            m.body.tickCount++;
            m.body.avatarState().tick(m.body.position(), new Vec3(m.vx / 20, m.vy / 20, m.vz / 20));
        }
        if (preview != null) {
            preview.body.tickCount++;
            preview.body.avatarState().tick(preview.body.position(), Vec3.ZERO);
        }
    }

    /** Appelé à la fin de l'extraction des entités : ajoute les minis visibles à la liste que le jeu va dessiner. */
    public static void extract(LevelRenderState out, EntityRenderDispatcher dispatcher, Vec3 cam, float pt) {
        Minecraft mc = Minecraft.getInstance();
        long now = System.nanoTime();
        float dt = Math.min(0.1f, (now - last) / 1e9f);
        last = now;
        if (mc.level == null || mc.player == null) return;
        if (!Cosmetics.anyWorn(Cosmetics.Type.PET)) {
            if (!MINIS.isEmpty()) {
                MINIS.values().forEach(MiniSkinPet::drop);
                MINIS.clear();
            }
            return;
        }
        frame++;
        float time = PetFx.freezeTime > 0 ? PetFx.freezeTime : (float) ((System.currentTimeMillis() % 3_600_000L) / 1000.0);
        for (Player p : mc.level.players()) {
            Cosmetics.Item pet = Cosmetics.worn(p, Cosmetics.Type.PET);
            if (pet == null || !pet.id().equals("mini_skin") || p.isInvisible() || p.distanceToSqr(cam) > 64 * 64) continue;
            Mini m = MINIS.get(p.getId());
            if (m == null || m.body.level() != mc.level) {
                if (m != null) drop(m);
                m = new Mini(mc.level);
                MINIS.put(p.getId(), m);
            }
            m.seen = frame;
            sync(m, p);
            float yaw = (float) Math.toRadians(net.minecraft.util.Mth.rotLerp(pt, p.yBodyRotO, p.yBodyRot));
            double px = net.minecraft.util.Mth.lerp(pt, p.xo, p.getX()), py = net.minecraft.util.Mth.lerp(pt, p.yo, p.getY()),
                    pz = net.minecraft.util.Mth.lerp(pt, p.zo, p.getZ());
            float amp = follow(mc, m, p, px, py, pz, yaw, dt);
            int fl = m.flags;
            boolean fly = (fl & FLY) != 0, swimming = (fl & SWIM) != 0;
            float hs = (float) Math.sqrt(m.vx * m.vx + m.vz * m.vz);
            // assis : le propriétaire est assis (monture, siège) et le mini ne court pas pour le rattraper
            boolean sit = p.isPassenger() && !fly && !swimming && hs < 1.5f;
            boolean crouch = p.isCrouching() && !fly && !swimming && !sit;
            // jambes à l'horizontale : on abaisse le corps pour que le mini soit posé au sol
            m.sitDy += ((sit ? -0.5f * m.size : 0) - m.sitDy) * (1 - (float) Math.exp(-dt * 10));
            place(m.body, m.x, m.y + m.sitDy, m.z, m.yaw);
            EntityRenderState st = dispatcher.extractEntity(m.body, pt);
            if (st instanceof AvatarRenderState as) {
                // vanilla : jambes = cos(pos * 0,6662) * 1,4 * vitesse
                as.walkAnimationPos = m.phase / 0.6662f;
                as.walkAnimationSpeed = fly || sit ? 0 : amp * 0.8f;
                as.ageInTicks = time * 20;
                as.bodyRot = m.yaw;
                as.yRot = 0;
                as.xRot = fly || m.swim > 0 ? m.pitch : Mesh.sin(time * 0.9f) * 3f;
                as.isFallFlying = fly;
                as.fallFlyingTimeInTicks = m.flyTime;
                as.shouldApplyFlyingYRot = false;
                as.swimAmount = m.swim;
                as.isVisuallySwimming = swimming;
                as.isInWater = (fl & WATER) != 0;
                as.isCrouching = crouch;
                as.isPassenger = sit;
                as.pose = fly ? Pose.FALL_FLYING : swimming ? Pose.SWIMMING : crouch ? Pose.CROUCHING : Pose.STANDING;
                as.nameTag = null;
                as.scoreText = null;
                as.outlineColor = 0;
            }
            out.entityRenderStates.add(st);
        }
        for (Iterator<Mini> it = MINIS.values().iterator(); it.hasNext(); ) {
            Mini m = it.next();
            if (m.seen != frame) {
                drop(m);
                it.remove();
            }
        }
    }

    private static void place(ClientMannequin e, double x, double y, double z, float yaw) {
        e.setPos(x, y, z);
        e.setYRot(yaw);
        e.setXRot(0);
        e.yBodyRot = e.yBodyRotO = yaw;
        e.yHeadRot = e.yHeadRotO = yaw;
        e.setOldPosAndRot();
    }

    /** Point du chemin du propriétaire : position, abscisse curviligne (odomètre) et état à cet endroit. */
    record Pt(double x, double y, double z, double s, int flags) {}

    static final int FLY = 1, SWIM = 2, WATER = 4, SEAT = 8;
    /** Distance (le long du chemin) à laquelle le mini s'arrête derrière son propriétaire. */
    private static final double FOLLOW = 1.8;
    /** Pas d'enregistrement du chemin, longueur gardée, retard au-delà duquel le mini coupe, saut = téléportation. */
    private static final double STEP = 0.15, KEEP = 64, LOST = 48, TELEPORT = 24;

    private static int state(Player p) {
        int f = 0;
        if (p.isFallFlying()) f |= FLY;
        if (p.isVisuallySwimming()) f |= SWIM;
        if (p.isInWater()) f |= WATER;
        if (p.isPassenger()) f |= SEAT;
        return f;
    }

    private static double dist(double ax, double ay, double az, double bx, double by, double bz) {
        double dx = ax - bx, dy = ay - by, dz = az - bz;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /**
     * Point du chemin à l'abscisse {@code s} : x, y, z et l'état du propriétaire quand il y est passé.
     * Le dernier tronçon va du dernier point enregistré à la position actuelle du propriétaire.
     */
    private static double[] at(Mini m, double s, double px, double py, double pz, double ps, int live) {
        double nx = px, ny = py, nz = pz, ns = ps;
        int nf = live;
        for (Iterator<Pt> it = m.trail.descendingIterator(); it.hasNext(); ) {
            Pt q = it.next();
            if (q.s() <= s) {
                double len = ns - q.s(), t = len < 1e-6 ? 0 : Math.min(1, (s - q.s()) / len);
                return new double[]{q.x() + (nx - q.x()) * t, q.y() + (ny - q.y()) * t, q.z() + (nz - q.z()) * t, q.flags()};
            }
            nx = q.x();
            ny = q.y();
            nz = q.z();
            ns = q.s();
            nf = q.flags();
        }
        return new double[]{nx, ny, nz, nf};
    }

    /** Repart de zéro (apparition, changement de monde, vraie téléportation) : posé juste derrière le propriétaire. */
    private static void reset(Minecraft mc, Mini m, double px, double py, double pz, float yawRad, int live) {
        double bx = px + Mesh.sin(yawRad) * FOLLOW, bz = pz - Mesh.cos(yawRad) * FOLLOW;
        double by = (live & (FLY | SWIM)) != 0 ? py : ground(mc, (float) bx, py, (float) bz);
        m.trail.clear();
        m.trail.addLast(new Pt(bx, by, bz, 0, live));
        m.trail.addLast(new Pt(px, py, pz, dist(bx, by, bz, px, py, pz), live));
        m.ms = m.speed = 0;
        m.ox = m.oy = m.oz = 0;
        m.x = bx;
        m.y = by;
        m.z = bz;
        m.vx = m.vy = m.vz = 0;
        m.yaw = (float) Math.toDegrees(yawRad);
        m.pitch = m.seatDy = m.flyTime = 0;
        m.flags = live;
        m.swim = (live & SWIM) != 0 ? 1 : 0;
        m.init = true;
    }

    /** Déplace le mini sur l'abscisse {@code ns} sans saut visible : l'écart glisse ensuite jusqu'à zéro. */
    private static void rebase(Mini m, double ns, double px, double py, double pz, double ps, int live) {
        double[] a = at(m, m.ms, px, py, pz, ps, live), b = at(m, ns, px, py, pz, ps, live);
        m.ox += a[0] - b[0];
        m.oy += a[1] - b[1];
        m.oz += a[2] - b[2];
        m.ms = ns;
        if (dist(m.ox, m.oy, m.oz, 0, 0, 0) > TELEPORT) m.ox = m.oy = m.oz = 0;
    }

    /**
     * Suit le chemin réellement pris par le propriétaire (enregistré point par point), sans décalage fixe par rapport
     * à son orientation : le mini marche dans ses pas et s'arrête à {@link #FOLLOW} derrière lui. Raccourcit quand le
     * chemin boucle, ne se téléporte que pour un vrai saut (monde, /tp lointain). Retourne l'amplitude de marche 0..1.
     */
    private static float follow(Minecraft mc, Mini m, Player p, double px, double py, double pz, float yawRad, float dt) {
        int live = state(p);
        if (!m.init || dist(px, py, pz, m.lpx, m.lpy, m.lpz) > TELEPORT) reset(mc, m, px, py, pz, yawRad, live);
        m.lpx = px;
        m.lpy = py;
        m.lpz = pz;

        Pt head = m.trail.peekLast();
        double hd = dist(head.x(), head.y(), head.z(), px, py, pz);
        if (hd > STEP || head.flags() != live) {
            head = new Pt(px, py, pz, head.s() + hd, live);
            m.trail.addLast(head);
            hd = 0;
        }
        double ps = head.s() + hd;

        // trop loin derrière (chemin très long) : reprend un peu derrière le propriétaire, en glissant
        if (ps - m.ms > LOST) rebase(m, ps - 6, px, py, pz, ps, live);

        // le chemin boucle (demi-tour, cercle) : saute au point le plus récent qui passe tout près du mini
        double[] c = at(m, m.ms, px, py, pz, ps, live);
        for (Iterator<Pt> it = m.trail.descendingIterator(); it.hasNext(); ) {
            Pt q = it.next();
            if (q.s() <= m.ms + 1.5) break;
            double d = dist(q.x(), q.y(), q.z(), c[0], c[1], c[2]);
            if (d < 1.2 && q.s() - m.ms > d * 2 + 1.5) {
                rebase(m, q.s(), px, py, pz, ps, live);
                c = at(m, m.ms, px, py, pz, ps, live);
                break;
            }
        }

        // vitesse le long du chemin : rattrape d'autant plus vite qu'il est en retard (suit aussi un vol en élytres)
        double e = ps - m.ms - FOLLOW;
        boolean near = dist(c[0], c[1], c[2], px, py, pz) <= FOLLOW;
        double target = e > 0 && !near ? e * (4 + 0.25 * e) : 0;
        m.speed += (target - m.speed) * (1 - Math.exp(-dt * (target < m.speed ? 10 : 5)));
        m.ms = Math.min(m.ms + Math.max(0, m.speed) * dt, Math.max(m.ms, ps - 1.0));

        // oublie le chemin déjà parcouru
        while (m.trail.size() > 2) {
            Iterator<Pt> it = m.trail.iterator();
            Pt first = it.next(), second = it.next();
            if (second.s() > m.ms || (first.s() > ps - KEEP && m.trail.size() < 2048)) break;
            m.trail.pollFirst();
        }

        double[] n = at(m, m.ms, px, py, pz, ps, live);
        int fl = (int) n[3];
        m.flags = fl;
        float decay = (float) Math.exp(-dt * 5);
        m.ox *= decay;
        m.oy *= decay;
        m.oz *= decay;
        double nx = n[0] + m.ox, ny = n[1] + m.oy, nz = n[2] + m.oz;
        // propriétaire sur une monture ou un siège : le chemin est en hauteur, le mini reste au sol
        float seat = (fl & SEAT) != 0 ? ground(mc, (float) nx, ny, (float) nz) - (float) ny : 0;
        m.seatDy += (seat - m.seatDy) * (1 - (float) Math.exp(-dt * 10));
        ny += m.seatDy;
        if (dt > 0) {
            double k = 1 - Math.exp(-dt * 12);
            m.vx += ((nx - m.x) / dt - m.vx) * k;
            m.vy += ((ny - m.y) / dt - m.vy) * k;
            m.vz += ((nz - m.z) / dt - m.vz) * k;
        }
        m.x = nx;
        m.y = ny;
        m.z = nz;

        // orientation : sens de la marche ; à l'arrêt, regarde son propriétaire
        float hs = (float) Math.sqrt(m.vx * m.vx + m.vz * m.vz);
        float want = m.yaw, rate = 4;
        if (hs > 0.4f) {
            want = (float) Math.toDegrees(Math.atan2(-m.vx, m.vz));
            rate = 10;
        } else if (dist(px, 0, pz, m.x, 0, m.z) > 0.3) {
            want = (float) Math.toDegrees(Math.atan2(-(px - m.x), pz - m.z));
        }
        float diff = ((want - m.yaw) % 360 + 540) % 360 - 180;
        m.yaw += diff * (1 - (float) Math.exp(-dt * rate));
        // inclinaison (vol, nage) : suit la pente de la trajectoire
        float sp = (float) Math.sqrt(hs * hs + m.vy * m.vy);
        float wantPitch = sp > 1 ? (float) -Math.toDegrees(Math.atan2(m.vy, hs)) : 0;
        m.pitch += (wantPitch - m.pitch) * (1 - (float) Math.exp(-dt * 6));
        m.swim = (fl & SWIM) != 0 ? Math.min(1, m.swim + dt * 1.8f) : Math.max(0, m.swim - dt * 1.8f);
        m.flyTime = (fl & FLY) != 0 ? m.flyTime + dt * 20 : 0;
        m.phase += dt * hs * 4.2f;
        return Math.min(1, hs / 2.5f);
    }

    /** Mini de l'écran de réglages : mêmes skin, tête, équipement et cosmétiques que le mien, immobile. */
    public static Mini preview() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return null;
        if (preview == null || preview.body.level() != mc.level) {
            if (preview != null) drop(preview);
            preview = new Mini(mc.level);
        }
        sync(preview, mc.player);
        place(preview.body, mc.player.getX(), mc.player.getY(), mc.player.getZ(), 0);
        return preview;
    }

    private static float ground(Minecraft mc, float x, double py, float z) {
        if (mc.level == null) return (float) py;
        BlockPos.MutableBlockPos bp = new BlockPos.MutableBlockPos();
        for (int dy = 1; dy >= -3; dy--) {
            bp.set(Math.floor(x), Math.floor(py) + dy - 1, Math.floor(z));
            var shape = mc.level.getBlockState(bp).getCollisionShape(mc.level, bp);
            if (!shape.isEmpty()) return (float) (bp.getY() + shape.max(net.minecraft.core.Direction.Axis.Y));
        }
        return (float) py;
    }
}
