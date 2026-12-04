package com.untamed.clanwar;

import java.io.File;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

public final class UntamedClanWar extends JavaPlugin {

    private YamlConfiguration configuration;
    private Settings settings;
    private Messages messages;
    private ClanManager clanManager;
    private CoreManager coreManager;
    private VoteManager voteManager;
    private LootManager lootManager;
    private CutsceneManager cutsceneManager;
    private HudManager hudManager;
    private GameManager gameManager;
    private Invites invites;
    private Heads heads;
    private Beacons beacons;
    private EzRecipes ezRecipes;

    @Override
    public void onEnable() {
        for (String fileName : new String[] {"config.yml", "messages.yml", "loot.yml"}) {
            if (!new File(getDataFolder(), fileName).exists()) {
                saveResource(fileName, false);
            }
        }
        configuration = Resources.load(this, "config.yml");
        settings = new Settings();
        settings.load(configuration);
        messages = new Messages();
        messages.load(Resources.load(this, "messages.yml"));
        clanManager = new ClanManager(this);
        clanManager.load();
        coreManager = new CoreManager(this);
        voteManager = new VoteManager(this);
        lootManager = new LootManager(this);
        lootManager.load(Resources.load(this, "loot.yml"));
        cutsceneManager = new CutsceneManager(this);
        hudManager = new HudManager(this);
        invites = new Invites(this);
        heads = new Heads(this);
        beacons = new Beacons(this);
        ezRecipes = new EzRecipes(this);
        gameManager = new GameManager(this);

        getServer().getPluginManager().registerEvents(new GameListener(this), this);
        getServer().getPluginManager().registerEvents(new GuiListener(this), this);

        PluginCommand command = getCommand("clanwar");
        if (command == null) {
            getLogger().severe("Command clanwar is missing from plugin.yml");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        ClanWarCommand executor = new ClanWarCommand(this);
        command.setExecutor(executor);
        command.setTabCompleter(executor);
        lootManager.startTask();
        ezRecipes.register();
    }

    @Override
    public void onDisable() {
        if (gameManager != null) {
            gameManager.shutdown();
        }
        if (ezRecipes != null) {
            ezRecipes.unregister();
        }
        if (cutsceneManager != null) {
            cutsceneManager.shutdown();
        }
        if (lootManager != null) {
            lootManager.shutdown();
        }
        if (clanManager != null) {
            clanManager.saveBlocking();
        }
    }

    // readers
    void reloadAll(CommandSender initiator) {
        getServer().getScheduler().runTaskAsynchronously(this, () -> {
            YamlConfiguration newConfiguration = Resources.load(this, "config.yml");
            YamlConfiguration newMessages = Resources.load(this, "messages.yml");
            YamlConfiguration newLoot = Resources.load(this, "loot.yml");
            getServer().getScheduler().runTask(this, () -> {
                configuration = newConfiguration;
                settings.load(newConfiguration);
                messages.load(newMessages);
                lootManager.load(newLoot);
                ezRecipes.register();
                hudManager.restyle();
                messages.send(initiator, "command.reloaded");
            });
        });
    }

    YamlConfiguration config() {
        return configuration;
    }

    Settings settings() {
        return settings;
    }

    Messages messages() {
        return messages;
    }

    ClanManager clans() {
        return clanManager;
    }

    CoreManager cores() {
        return coreManager;
    }

    VoteManager votes() {
        return voteManager;
    }

    LootManager loot() {
        return lootManager;
    }

    CutsceneManager cutscenes() {
        return cutsceneManager;
    }

    HudManager hud() {
        return hudManager;
    }

    Heads heads() {
        return heads;
    }

    Beacons beacons() {
        return beacons;
    }

    EzRecipes ez() {
        return ezRecipes;
    }

    Invites invites() {
        return invites;
    }

    GameManager game() {
        return gameManager;
    }
}
