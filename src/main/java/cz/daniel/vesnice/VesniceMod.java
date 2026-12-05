package cz.daniel.vesnice;

import cz.daniel.vesnice.hulka.HulkaUdalosti;
import cz.daniel.vesnice.hulka.Obrys;
import cz.daniel.vesnice.prikaz.VesnicePrikaz;
import cz.daniel.vesnice.stavba.Stavitel;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class VesniceMod implements ModInitializer {
    public static final String MOD_ID = "vesnice";
    public static final Logger LOG = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitialize() {
        CommandRegistrationCallback.EVENT.register((dispatcher, ctx, sel) -> VesnicePrikaz.registruj(dispatcher));
        HulkaUdalosti.registruj();
        Obrys.registruj();
        Stavitel.registruj();
        LOG.info("Vesnice: nacteno (zony + hulka + stavba)");
    }
}
