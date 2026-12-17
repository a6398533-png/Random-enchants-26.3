package com.example.randomench;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;

public class RandomEnchantsMod implements ModInitializer {
	// Настройки (20 тиков = 1 секунда)
	private static final int ADD_PERIOD = 30 * 20;    // новое зачарование
	private static final int REROLL_PERIOD = 10 * 20; // смена уровня, когда есть все
	private static final int MAX_LEVEL = 255;

	private int ticks = 0;

	@Override
	public void onInitialize() {
		ServerTickEvents.END_SERVER_TICK.register(this::onTick);
	}

	private void onTick(MinecraftServer server) {
		ticks++;
		boolean add = ticks % ADD_PERIOD == 0;
		boolean reroll = ticks % REROLL_PERIOD == 0;

		List<Holder<Enchantment>> all = new ArrayList<>();
		server.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).listElements().forEach(all::add);

		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			if (!player.isSpectator()) {
				update(player.getInventory(), all, add, reroll);
			}
		}
	}

	private void update(Inventory inventory, List<Holder<Enchantment>> all, boolean add, boolean reroll) {
		// Группируем слоты по виду предмета
		Map<Item, List<Integer>> groups = new LinkedHashMap<>();
		for (int i = 0; i < inventory.getContainerSize(); i++) {
			ItemStack stack = inventory.getItem(i);
			if (!stack.isEmpty()) {
				groups.computeIfAbsent(stack.getItem(), k -> new ArrayList<>()).add(i);
			}
		}

		for (List<Integer> slots : groups.values()) {
			// Образец: стак этого предмета с наибольшим числом зачарований
			ItemEnchantments shared = ItemEnchantments.EMPTY;
			for (int slot : slots) {
				ItemEnchantments current = enchantmentsOf(inventory.getItem(slot));
				if (current.keySet().size() > shared.keySet().size()) {
					shared = current;
				}
			}

			ItemEnchantments result = shared;
			boolean changed = false;

			if (shared.isEmpty()) {
				result = addRandom(shared, all); // новый предмет получает чары сразу
				changed = true;
			} else if (shared.keySet().size() < all.size()) {
				if (add) {
					result = addRandom(shared, all);
					changed = true;
				}
			} else if (reroll) {
				result = rerollOne(shared);
				changed = true;
			}

			for (int slot : slots) {
				ItemStack stack = inventory.getItem(slot);
				// Между циклами трогаем только незачарованные стаки (только что подобранные)
				if (changed || enchantmentsOf(stack).isEmpty()) {
					if (!result.equals(enchantmentsOf(stack))) {
						stack.set(DataComponents.ENCHANTMENTS, result);
						merge(inventory, slot);
						inventory.setChanged();
					}
				}
			}
		}
	}

	private static ItemEnchantments enchantmentsOf(ItemStack stack) {
		return stack.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
	}

	private static int randomLevel() {
		return ThreadLocalRandom.current().nextInt(1, MAX_LEVEL + 1);
	}

	private static ItemEnchantments addRandom(ItemEnchantments current, List<Holder<Enchantment>> all) {
		List<Holder<Enchantment>> missing = new ArrayList<>(all);
		missing.removeIf(current.keySet()::contains);
		if (missing.isEmpty()) {
			return current;
		}
		ItemEnchantments.Mutable mutable = new ItemEnchantments.Mutable(current);
		mutable.set(missing.get(ThreadLocalRandom.current().nextInt(missing.size())), randomLevel());
		return mutable.toImmutable();
	}

	private static ItemEnchantments rerollOne(ItemEnchantments current) {
		List<Holder<Enchantment>> present = new ArrayList<>(current.keySet());
		ItemEnchantments.Mutable mutable = new ItemEnchantments.Mutable(current);
		mutable.set(present.get(ThreadLocalRandom.current().nextInt(present.size())), randomLevel());
		return mutable.toImmutable();
	}

	// Складывает перечарованный стак с таким же, чтобы не забивать инвентарь
	private static void merge(Inventory inventory, int from) {
		if (!isStorageSlot(from)) {
			return;
		}
		ItemStack source = inventory.getItem(from);
		for (int i = 0; i < inventory.getContainerSize() && !source.isEmpty(); i++) {
			if (i == from || !isStorageSlot(i)) {
				continue;
			}
			ItemStack target = inventory.getItem(i);
			if (!target.isEmpty() && ItemStack.isSameItemSameComponents(source, target)) {
				int moved = Math.min(source.getCount(), target.getMaxStackSize() - target.getCount());
				if (moved > 0) {
					target.grow(moved);
					source.shrink(moved);
				}
			}
		}
	}

	// 0-35: основной инвентарь, 40: вторая рука (броню не трогаем)
	private static boolean isStorageSlot(int slot) {
		return slot < 36 || slot == 40;
	}
}
