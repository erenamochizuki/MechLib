package data.scripts.combat;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.BaseCombatLayeredRenderingPlugin;
import com.fs.starfarer.api.combat.CombatEngineLayers;
import com.fs.starfarer.api.combat.CombatEntityAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ViewportAPI;
import com.fs.starfarer.api.graphics.SpriteAPI;
import com.fs.starfarer.api.loading.WeaponSlotAPI;
import org.lwjgl.util.vector.Vector2f;

import java.awt.Color;

/** One marker for the player. Selection, reservation and piloting remain with the two controllers. */
public final class Moci_NavigationIndicator extends BaseCombatLayeredRenderingPlugin {
    private static final String KEY = "mechlib_navigation_indicator";
    private static final Color MINT = new Color(65, 244, 158);
    private static final Color AMBER = new Color(255, 180, 60);
    private static final Color BLUE = new Color(58, 166, 255);
    private static final float PERIOD = 2.2f;
    private static final float CYCLE = (float) (2 * Math.PI / PERIOD);
    private static final float FADE = .25f;

    private final ShipAPI owner, host;
    private final boolean refit;
    private final CombatEntityAPI anchor;
    private final SpriteAPI brackets, bearing, arc, limit, guides, lights;
    private float facing, sweep, elapsed, fade;
    private boolean confirmed, expired;

    private Moci_NavigationIndicator(ShipAPI owner, ShipAPI host, boolean refit) {
        super(CombatEngineLayers.ABOVE_SHIPS_LAYER);
        this.owner = owner;
        this.host = host;
        this.refit = refit;
        var settings = Global.getSettings();
        brackets = refit ? null : settings.getSprite("mechlib", "dock_brackets");
        bearing = refit ? null : settings.getSprite("mechlib", "dock_bearing");
        arc = refit ? null : settings.getSprite("mechlib", "dock_arc");
        limit = refit ? null : settings.getSprite("mechlib", "dock_limit");
        guides = refit ? settings.getSprite("mechlib", "refit_guides") : null;
        lights = refit ? settings.getSprite("mechlib", "refit_lights") : null;
        anchor = Global.getCombatEngine().addLayeredRenderingPlugin(this);
    }

    public static boolean turret(ShipAPI owner, ShipAPI host, WeaponSlotAPI slot, boolean accepted) {
        if (slot == null || host == null || !host.isAlive()) {
            clearTurret(owner);
            return false;
        }
        return show(owner, host, false, slot.computePosition(host), slot.computeMidArcAngle(host), slot.getArc(), accepted);
    }

    public static void clearTurret(ShipAPI owner) { clear(owner, false); }

    public static void clearRefit(ShipAPI owner) { clear(owner, true); }

    public static void refit(ShipAPI owner, ShipAPI host, Vector2f location, float facing, boolean accepted) {
        show(owner, host, true, location, facing, 0f, accepted);
    }

    private static void clear(ShipAPI owner, boolean refit) {
        if (owner.getCustomData().get(KEY) instanceof Moci_NavigationIndicator marker && marker.refit == refit) {
            marker.expired = true;
            owner.removeCustomData(KEY);
        }
    }

    private static boolean show(ShipAPI owner, ShipAPI host, boolean refit, Vector2f location, float facing,
                                float sweep, boolean accepted) {
        if (owner != Global.getCombatEngine().getPlayerShip() || location == null) {
            clear(owner, refit);
            return false;
        }
        Object current = owner.getCustomData().get(KEY);
        Moci_NavigationIndicator marker;
        if (current instanceof Moci_NavigationIndicator old && old.host == host && old.refit == refit
                && !old.confirmed && !old.isExpired()) {
            marker = old;
        } else {
            if (current instanceof Moci_NavigationIndicator old) old.expired = true;
            marker = new Moci_NavigationIndicator(owner, host, refit);
            owner.setCustomData(KEY, marker);
        }
        marker.anchor.getLocation().set(location);
        marker.facing = facing - 90f; // The source images point up.
        marker.sweep = Math.max(0f, Math.min(360f, sweep));
        marker.confirmed = accepted;
        return true;
    }

    @Override public boolean isExpired() {
        if (expired) return true;
        var engine = Global.getCombatEngine();
        expired = owner != engine.getPlayerShip() || !owner.isAlive() || !host.isAlive()
                || !engine.isEntityInPlay(owner) || !engine.isEntityInPlay(host)
                || (!confirmed && owner.getShipTarget() != host);
        return expired;
    }

    @Override public void cleanup() {
        if (owner.getCustomData().get(KEY) == this) owner.removeCustomData(KEY);
    }

    @Override public void advance(float amount) {
        if (expired || Global.getCombatEngine().isPaused()) return;
        if (confirmed) {
            fade += amount;
            expired = fade >= FADE;
            if (expired) cleanup();
        } else {
            elapsed = (elapsed + amount) % PERIOD;
        }
    }

    @Override public void render(CombatEngineLayers layer, ViewportAPI viewport) {
        if (isExpired() || layer != this.layer) return;
        float breath = .5f - .5f * (float) Math.cos(elapsed * CYCLE);
        float progress = Math.min(1f, fade * (1f / FADE));
        float close = 1f - (1f - progress) * (1f - progress);
        float size = 64f * (.94f + .12f * breath) * (1f - .19f * close);
        float alpha = viewport.getAlphaMult() * (1f - progress * progress);
        if (refit) {
            draw(guides, size, facing, confirmed ? Color.WHITE : BLUE, alpha);
            for (int i = 0; i < 3; i++) {
                float pulse = (float) Math.cos(elapsed * CYCLE * 2f + i * 1.55f);
                float light = confirmed ? 1f : .62f + .38f * pulse;
                draw(lights, size * (.76f + i * .12f), facing, confirmed ? Color.WHITE : BLUE, alpha * light);
            }
        } else {
            // The brackets breathe. The angular scale stays fixed on the real arc, even during confirmation.
            if (sweep > 0f) {
                float start = facing - sweep * .5f;
                int steps = Math.max(1, Math.round(sweep * .125f));
                float step = sweep / steps;
                for (int i = 0; i < steps; i++) {
                    draw(arc, 64f, start + (i + .5f) * step, AMBER, alpha * .9f);
                }
                if (sweep < 360f) {
                    draw(limit, 64f, start, Color.WHITE, alpha);
                    draw(limit, 64f, start + sweep, Color.WHITE, alpha);
                }
            }
            draw(brackets, size, facing, confirmed ? Color.WHITE : MINT, alpha);
            draw(bearing, 64f, facing, Color.WHITE, alpha);
        }
    }

    private void draw(SpriteAPI sprite, float size, float angle, Color color, float alpha) {
        sprite.setSize(size, size);
        sprite.setAngle(angle);
        sprite.setColor(color);
        Vector2f position = anchor.getLocation();
        // Keep a dark edge against bright hulls. Tiny arc ticks only need the luminous pass.
        if (sprite != arc) {
            sprite.setNormalBlend();
            sprite.setAlphaMult(alpha * .80f);
            sprite.renderAtCenter(position.x, position.y);
        }
        sprite.setAdditiveBlend();
        sprite.setAlphaMult(alpha * (sprite == arc ? 1f : .66f));
        sprite.renderAtCenter(position.x, position.y);
    }
}
