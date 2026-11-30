package nl.libreria.collector;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import nl.libreria.core.Ui;

/**
 * How everyone dies, for the death achievements: by what (fall, lava…, as Minecraft names the kind of damage), in which
 * worlds, and odd moments (three deaths in ten minutes, in full netherite, a totem in the bag instead of in a hand…).
 */
final class Deaths {
	/** Kinds of damage that say nothing about how (a command, unknown). */
	private static final Set<String> NOT_A_WAY = Set.of("generic", "generic_kill");

	/** What someone had on them just before dying (the body is emptied by the time the death is told). */
	private record Before(int tick, boolean netherite, boolean totemInBag, boolean full) {
	}

	private static final Map<UUID, Before> BEFORE = new HashMap<>();

	private Deaths() {
	}

	static void init() {
		ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) -> {
			if (CollectorMod.MODULE.on() && entity instanceof ServerPlayer p) {
				try {
					BEFORE.put(p.getUUID(), before(p));
				} catch (RuntimeException e) {
					nl.libreria.core.Libreria.LOG.warn("Deaths: could not look at a death", e);
				}
			}
			return true;
		});
		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
			if (CollectorMod.MODULE.on() && entity instanceof ServerPlayer p) {
				try {
					died(p, source, System.currentTimeMillis());
				} catch (RuntimeException e) {
					nl.libreria.core.Libreria.LOG.warn("Deaths: could not count a death", e);
				}
			}
		});
		ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, p, alive) -> {
			if (alive || !CollectorMod.MODULE.on()) return;
			CollectorMod.Data d = CollectorMod.STORE.get(p);
			d.lastRespawn = System.currentTimeMillis();
			CollectorMod.STORE.markDirty(p);
			// Back on your feet: then the banners for what this death earned
			CollectorMod.check(p);
		});
	}

	static void forget(UUID id) {
		BEFORE.remove(id);
	}

	private static Before before(ServerPlayer p) {
		boolean netherite = p.getItemBySlot(EquipmentSlot.HEAD).is(Items.NETHERITE_HELMET) && p.getItemBySlot(EquipmentSlot.CHEST).is(Items.NETHERITE_CHESTPLATE)
				&& p.getItemBySlot(EquipmentSlot.LEGS).is(Items.NETHERITE_LEGGINGS) && p.getItemBySlot(EquipmentSlot.FEET).is(Items.NETHERITE_BOOTS);
		boolean inHand = p.getMainHandItem().is(Items.TOTEM_OF_UNDYING) || p.getOffhandItem().is(Items.TOTEM_OF_UNDYING);
		boolean full = true, totem = false;
		var inv = p.getInventory();
		// Slots 0–35: the hotbar and the inventory itself
		for (int i = 0; i < 36; i++) {
			ItemStack st = inv.getItem(i);
			if (st.isEmpty()) full = false;
			if (st.is(Items.TOTEM_OF_UNDYING)) totem = true;
		}
		return new Before(p.level().getServer().getTickCount(), netherite, totem && !inHand, full);
	}

	/** The kind of damage, as Minecraft names it ("fall", "lava"…); "own_explosion" for your own TNT. */
	static String cause(ServerPlayer p, DamageSource source) {
		String type = source.typeHolder().unwrapKey().map(k -> k.identifier().getPath()).orElse("generic");
		if ((type.equals("explosion") || type.equals("player_explosion")) && source.getEntity() == p) return "own_explosion";
		if ((type.equals("magic") || type.equals("indirect_magic")) && (source.getEntity() == null || source.getEntity() == p)) return "own_magic";
		return type;
	}

	static void died(ServerPlayer p, DamageSource source, long now) {
		CollectorMod.Data d = CollectorMod.STORE.get(p);
		d.deathCauses.merge(cause(p, source), 1L, Long::sum);
		d.deathWorlds.add(p.level().dimension().identifier().getPath());
		// Odd moments
		d.recentDeaths.add(now);
		while (d.recentDeaths.size() > 20) d.recentDeaths.removeFirst();
		long inTen = d.recentDeaths.stream().filter(t -> now - t <= 10 * 60 * 1000L).count();
		if (inTen >= 3) d.deathMoments.add("hat_trick");
		LocalDate today = day(now);
		long sameDay = d.recentDeaths.stream().filter(t -> day(t).equals(today)).count();
		if (sameDay >= 10) d.deathMoments.add("bad_day");
		if (Ui.customStat(p, "play_time") < 72000) d.deathMoments.add("new");
		Before b = BEFORE.remove(p.getUUID());
		if (b != null && b.tick() == p.level().getServer().getTickCount()) {
			if (b.netherite()) d.deathMoments.add("netherite");
			if (b.totemInBag()) d.deathMoments.add("totem");
			if (b.full()) d.deathMoments.add("full");
		}
		CollectorMod.STORE.markDirty(p);
	}

	private static LocalDate day(long millis) {
		return Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate();
	}

	// ---------------------------------------------------------------- for the achievements

	/** Deaths by these kinds of damage. */
	static Catalog.Counter by(String... causes) {
		return new Catalog.Counter((p, d) -> {
			long n = 0;
			for (String c : causes) n += d.deathCauses.getOrDefault(c, 0L);
			return n;
		});
	}

	/** How many different ways you died. */
	static Catalog.Counter ways() {
		return new Catalog.Counter((p, d) -> d.deathCauses.keySet().stream().filter(c -> !NOT_A_WAY.contains(c)).count());
	}

	/** Died in all three worlds (1), or not yet (0). */
	static Catalog.Counter everyWorld() {
		return new Catalog.Counter((p, d) -> d.deathWorlds.containsAll(Set.of("overworld", "the_nether", "the_end")) ? 1 : 0);
	}

	/** Had this odd moment (1), or not yet (0). */
	static Catalog.Counter moment(String m) {
		return new Catalog.Counter((p, d) -> d.deathMoments.contains(m) ? 1 : 0);
	}
}
