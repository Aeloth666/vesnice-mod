package cz.daniel.vesnice.hulka;

import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;

/**
 * Levý klik = roh 1 (blok se nerozbije – riziko 5), pravý klik = roh 2.
 * Oprávnění se kontroluje při každém použití; ne-OP s hůlkou = obyčejný blaze rod.
 */
public final class HulkaUdalosti {
    private HulkaUdalosti() {}

    public static void registruj() {
        AttackBlockCallback.EVENT.register((player, level, hand, pos, dir) -> {
            if (level.isClientSide() || !(player instanceof ServerPlayer sp)) return InteractionResult.PASS;
            if (Hulka.jeStaveb(player.getItemInHand(hand)) && Hulka.smi(player)) {
                VyberStavby.nastav(sp, 1, pos);
                return InteractionResult.FAIL;
            }
            if (!Hulka.je(player.getItemInHand(hand)) || !Hulka.smi(player)) return InteractionResult.PASS;
            Vyber.nastav(sp, 1, pos);
            // FAIL = server kopání zruší a pošle klientovi blok zpět (i v creativu).
            return InteractionResult.FAIL;
        });

        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (level.isClientSide() || !(player instanceof ServerPlayer sp)) return InteractionResult.PASS;
            if (Hulka.jeStaveb(player.getItemInHand(hand)) && Hulka.smi(player)) {
                VyberStavby.nastav(sp, 2, hit.getBlockPos());
                return InteractionResult.SUCCESS;
            }
            if (!Hulka.je(player.getItemInHand(hand)) || !Hulka.smi(player)) return InteractionResult.PASS;
            Vyber.nastav(sp, 2, hit.getBlockPos());
            // Spotřebuje akci → neotevře truhlu, nepoloží blok z druhé ruky.
            return InteractionResult.SUCCESS;
        });

        // Pojistka: kdyby se rozbití přesto dostalo dál (např. jiný mod), hůlka v ruce OP blok nerozbije.
        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, be) ->
                !((Hulka.je(player.getMainHandItem()) || Hulka.jeStaveb(player.getMainHandItem())) && Hulka.smi(player)));

        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            Vyber.zapomen(handler.getPlayer().getUUID());
            VyberStavby.zapomen(handler.getPlayer().getUUID());
        });
    }
}
