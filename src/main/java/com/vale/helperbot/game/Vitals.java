package com.vale.helperbot.game;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.effect.MobEffectUtil;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.DefaultAttributes;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ItemStack;

/**
 * Effects, attributes and the data items carry (food, enchantments), as the game keeps them: these
 * moved to holders and components only a few versions ago.
 */
public final class Vitals {
	private Vitals() {
	}

	/** The oxygen bonus attribute (Respiration), 0 if none. */
	public static double oxygenBonus(LivingEntity e) {
		var bonus = e.getAttribute(Attributes.OXYGEN_BONUS);
		return bonus == null ? 0 : bonus.getValue();
	}

	/** Water breathing or conduit power. */
	public static boolean waterBreathing(LivingEntity e) {
		return MobEffectUtil.hasWaterBreathing(e);
	}

	public static boolean invisible(LivingEntity e) {
		return e.hasEffect(MobEffects.INVISIBILITY);
	}

	/** The hunger it fills when eaten, or -1 if it isn't food. */
	public static int nutrition(ItemStack stack) {
		FoodProperties food = stack.get(DataComponents.FOOD);
		return food == null ? -1 : food.nutrition();
	}

	/** Its enchantments, as a value to tell stacks apart by (equal for the same enchantments). */
	public static Object enchantments(ItemStack stack) {
		return stack.get(DataComponents.ENCHANTMENTS);
	}

	/** Works as a tool (mines some blocks faster). */
	public static boolean isTool(ItemStack stack) {
		return stack.has(DataComponents.TOOL);
	}

	/** The kind's maximum health as it spawns, or -1 if it has none (not a living thing). */
	@SuppressWarnings("unchecked")
	public static double defaultMaxHealth(EntityType<?> type) {
		return DefaultAttributes.hasSupplier(type)
				? DefaultAttributes.getSupplier((EntityType<? extends LivingEntity>) type).getValue(Attributes.MAX_HEALTH) : -1;
	}

	/** {attack damage, attack speed} of the bare hand. */
	public static double[] baseAttack(LivingEntity who) {
		return new double[]{who.getAttributeBaseValue(Attributes.ATTACK_DAMAGE), who.getAttributeBaseValue(Attributes.ATTACK_SPEED)};
	}

	/** Digging speed this item adds when held in the main hand (Efficiency). */
	public static double miningEfficiency(ItemStack stack) {
		double[] add = new double[1];
		stack.forEachModifier(EquipmentSlot.MAINHAND, (attribute, modifier) -> {
			if (attribute.equals(Attributes.MINING_EFFICIENCY)) {
				add[0] += modifier.amount();
			}
		});
		return add[0];
	}

	/** {attack damage, attack speed} this item adds when held in the main hand. */
	public static double[] attackBonus(ItemStack stack) {
		double[] add = new double[2];
		stack.forEachModifier(EquipmentSlot.MAINHAND, (attribute, modifier) -> {
			if (attribute.equals(Attributes.ATTACK_DAMAGE)) {
				add[0] += modifier.amount();
			} else if (attribute.equals(Attributes.ATTACK_SPEED)) {
				add[1] += modifier.amount();
			}
		});
		return add;
	}
}
