package cz.daniel.vesnice.hulka;

import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;

/**
 * Hůlka = vanilla blaze rod + značka v custom_data. Klient nic instalovat nemusí.
 */
public final class Hulka {
    private static final String ZNACKA = "vesnice_hulka";
    private static final String ZNACKA_STAVEB = "vesnice_hulka_staveb";

    private Hulka() {}

    public static ItemStack vytvor() {
        ItemStack s = new ItemStack(Items.BLAZE_ROD);
        CompoundTag tag = new CompoundTag();
        tag.putBoolean(ZNACKA, true);
        s.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        s.set(DataComponents.CUSTOM_NAME, Component.literal("Hůlka vesnice").withStyle(ChatFormatting.GOLD));
        s.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        return s;
    }

    /** Hůlka staveb = breeze rod; označí kvádr postavené budovy, která se pak uloží jako šablona. */
    public static ItemStack vytvorStaveb() {
        ItemStack s = new ItemStack(Items.BREEZE_ROD);
        CompoundTag tag = new CompoundTag();
        tag.putBoolean(ZNACKA_STAVEB, true);
        s.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        s.set(DataComponents.CUSTOM_NAME, Component.literal("Hůlka staveb").withStyle(ChatFormatting.AQUA));
        s.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        return s;
    }

    public static boolean jeStaveb(ItemStack s) {
        if (s.isEmpty() || !s.is(Items.BREEZE_ROD)) return false;
        CustomData d = s.get(DataComponents.CUSTOM_DATA);
        return d != null && d.copyTag().getBooleanOr(ZNACKA_STAVEB, false);
    }

    public static boolean drziStaveb(Player p) {
        return jeStaveb(p.getMainHandItem()) || jeStaveb(p.getOffhandItem());
    }

    public static boolean je(ItemStack s) {
        if (s.isEmpty() || !s.is(Items.BLAZE_ROD)) return false;
        CustomData d = s.get(DataComponents.CUSTOM_DATA);
        return d != null && d.copyTag().getBooleanOr(ZNACKA, false);
    }

    /** OP = úroveň gamemaster (2), stejně jako /gamemode apod. */
    public static boolean smi(Player p) {
        return p.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
    }

    public static boolean drzi(Player p) {
        return je(p.getMainHandItem()) || je(p.getOffhandItem());
    }
}
