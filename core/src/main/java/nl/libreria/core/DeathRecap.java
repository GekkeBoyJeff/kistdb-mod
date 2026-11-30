package nl.libreria.core;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;
import nl.libreria.core.dialog.Window;

/**
 * After you respawn: a short window with what happened (the death message, where and how far away) and buttons the
 * modules add, like "Show the way to your grave". Instead of a pile of chat lines; a setting turns it off.
 */
public final class DeathRecap {
	public static final Setting.Toggle ENABLED = Libreria.MODULE.toggle("death_recap", "What happened, after dying", true, Items.SKELETON_SKULL,
			"After respawning: a window with how and", "where you died, and the way back.").in(Domain.PLACES, "When you die");

	/** {@code cause}: Minecraft's kind of damage ("fall"…); {@code killer}: the kind of mob or "player", or "". */
	record Death(Component message, String dim, BlockPos pos, String cause, String killer, Component killerName) {
	}

	private static final Map<UUID, Death> LAST = new HashMap<>();
	/** Player → tick at which to show the window (a moment after respawning, so the world is there first). */
	private static final Map<UUID, Integer> PENDING = new HashMap<>();

	private DeathRecap() {
	}

	public static boolean enabled(ServerPlayer p) {
		return ENABLED.get(p);
	}

	public static void onDeath(ServerPlayer p, net.minecraft.world.damagesource.DamageSource source) {
		String cause = source.typeHolder().unwrapKey().map(k -> k.identifier().getPath()).orElse("generic");
		if ((cause.equals("explosion") || cause.equals("player_explosion")) && source.getEntity() == p) cause = "own_explosion";
		var by = source.getEntity();
		String killer = by == null || by == p ? "" : by instanceof ServerPlayer ? "player"
				: net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(by.getType()).getPath();
		Component killerName = by == null ? Component.empty() : by.getType().getDescription();
		LAST.put(p.getUUID(), new Death(p.getCombatTracker().getDeathMessage(), p.level().dimension().identifier().toString(),
				p.blockPosition(), cause, killer, killerName));
	}

	static void onRespawn(ServerPlayer p, int now) {
		if (ENABLED.get(p) && LAST.containsKey(p.getUUID())) PENDING.put(p.getUUID(), now + 15);
	}

	static void tick(MinecraftServer server, int now) {
		PENDING.entrySet().removeIf(e -> {
			if (e.getValue() > now) return false;
			ServerPlayer p = server.getPlayerList().getPlayer(e.getKey());
			if (p != null && p.isAlive()) open(p);
			return true;
		});
	}

	static void forget(UUID id) {
		LAST.remove(id);
		PENDING.remove(id);
	}

	/** The window itself. */
	public static void open(ServerPlayer p) {
		Death d = LAST.get(p.getUUID());
		if (d == null) return;
		Window w = Window.of(Ui.text("☠ You died", ChatFormatting.RED).withStyle(ChatFormatting.BOLD));
		w.text(Component.empty().append(d.message()).withStyle(ChatFormatting.WHITE));
		// How many times now, and a joke about how
		long n = Ui.customStat(p, "deaths");
		if (n > 0) {
			w.text(Component.empty().append(Ui.text("Death #" + Ui.n(n), ChatFormatting.RED))
					.append(Ui.text(" · ", ChatFormatting.DARK_GRAY)).append(Ui.text(quip(d, n), ChatFormatting.GRAY)));
		}
		String where = "At " + d.pos().getX() + " " + d.pos().getY() + " " + d.pos().getZ() + " in " + dimension(d.dim());
		if (p.level().dimension().identifier().toString().equals(d.dim())) {
			where += " · " + Math.round(Math.sqrt(p.blockPosition().distSqr(d.pos()))) + " m from here";
		}
		w.text(Ui.text(where, ChatFormatting.GRAY));
		// The modules' buttons say the rest ("Show the way to your grave · 23 items wait there"); their chat notes
		// would only say the same thing twice here
		List<Services.DeathAction> actions = Services.deathActions(p);
		if (actions.isEmpty()) for (Component note : Services.deathNotes(p)) w.text(note);
		for (Services.DeathAction a : actions) w.button(a.label(), a.tooltip(), a.run());
		if (!p.level().dimension().identifier().toString().equals(d.dim())) {
			w.text(Ui.text("Go back to " + dimension(d.dim()) + " to be shown the way there.", ChatFormatting.DARK_GRAY));
		}
		w.done().show(p);
	}

	/** A corny line about this death: a milestone, or how it happened (the same death, the same joke). */
	static String quip(Death d, long n) {
		if (n == 1) return "Your first death here. It gets easier.";
		if (n == 100) return "A hundred! Someone get this player a cake.";
		if (n == 1000) return "A thousand. The respawn screen knows you by name.";
		String byCause = switch (d.cause()) {
			case "fall" -> "Gravity remains undefeated.";
			case "lava" -> "Turns out the floor really was lava.";
			case "in_fire", "on_fire", "campfire" -> "Well done. Literally.";
			case "hot_floor" -> "Magma: not a great place to stand around.";
			case "drown" -> "Water 1, lungs 0.";
			case "cactus" -> "The cactus would like a word.";
			case "sweet_berry_bush" -> "Berry bad idea.";
			case "starve" -> "Should have packed a lunch.";
			case "in_wall" -> "The wall won.";
			case "cramming" -> "Personal space, please.";
			case "out_of_world" -> "The void says hi. Just hi.";
			case "lightning_bolt" -> "Shocking, really.";
			case "freeze" -> "Chill out. Too late.";
			case "falling_anvil" -> "Heavy news.";
			case "falling_stalactite", "stalagmite" -> "That was a pointed remark.";
			case "fly_into_wall" -> "Wings: great. Brakes: not included.";
			case "fireworks" -> "Went out with a bang.";
			case "own_explosion" -> "Self-destruct button: found.";
			case "bad_respawn_point" -> "Sleep is for the Overworld.";
			case "dragon_breath" -> "Bad breath, worse dragon.";
			case "outside_border" -> "There's an edge to this world. You found it.";
			case "ender_pearl" -> "Pearl, meet face.";
			case "thorns" -> "Thorny relationship, that one.";
			case "wither" -> "Wilted.";
			default -> null;
		};
		if (byCause != null) return byCause;
		String byWhom = switch (d.killer()) {
			case "creeper" -> "Sssssurprise.";
			case "zombie", "husk", "drowned", "zombie_villager" -> "Brains 1, you 0.";
			case "skeleton", "stray", "bogged", "parched" -> "Pincushion mode: on.";
			case "spider", "cave_spider" -> "Itsy bitsy. Not that bitsy.";
			case "enderman" -> "You looked. It noticed.";
			case "warden" -> "Shh. Too late.";
			case "witch" -> "Should have read the label.";
			case "phantom" -> "Should have slept.";
			case "bee" -> "Bee-trayed.";
			case "wolf" -> "Bad dog.";
			case "iron_golem" -> "The golem was not amused.";
			case "player" -> "Nothing personal. Probably.";
			case "" -> null;
			default -> "The " + d.killerName().getString().toLowerCase(java.util.Locale.ROOT) + " sends its regards.";
		};
		if (byWhom != null) return byWhom;
		String[] any = {"The respawn button missed you.", "Back so soon?", "Who's counting? This counter is.",
				"Practice makes perfect. Eventually.", "Respawn, rinse, repeat."};
		return any[(int) (n % any.length)];
	}

	static String dimension(String dim) {
		return switch (dim) {
			case "minecraft:overworld" -> "the Overworld";
			case "minecraft:the_nether" -> "the Nether";
			case "minecraft:the_end" -> "the End";
			default -> dim.substring(dim.indexOf(':') + 1).replace('_', ' ');
		};
	}
}
