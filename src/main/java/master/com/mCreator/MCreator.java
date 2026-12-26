package master.com.mCreator;

import master.com.mCreator.actor.ActorListener;
import master.com.mCreator.actor.ActorManager;
import master.com.mCreator.command.MCreatorCommand;
import master.com.mCreator.mcp.McpServer;
import master.com.mCreator.mcp.McpTools;
import master.com.mCreator.nms.PacketBridge;
import master.com.mCreator.npc.SkinCache;
import master.com.mCreator.record.RecordingService;
import master.com.mCreator.scene.ActionExecutor;
import master.com.mCreator.scene.SceneManager;
import org.bukkit.NamespacedKey;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * MCreator - AI-directed fake players for making Minecraft clips.
 *
 * <pre>
 *  Claude ──MCP──▶ McpServer ──▶ McpTools ──▶ ActionExecutor ──▶ Actors (fake players)
 *                                     │                    └──▶ RecordingService ──plugin msg──▶ Companion mod ──▶ Flashback
 *                                     └──▶ SceneManager (timed scripts, uses ActionExecutor)
 * </pre>
 */
public final class MCreator extends JavaPlugin {

    /** Marks actor bodies so they can be found (and cleaned up) after a crash. */
    public static NamespacedKey BODY_KEY;

    private SkinCache skins;
    private ActorManager actors;
    private RecordingService recording;
    private ActionExecutor executor;
    private SceneManager scenes;
    private McpServer mcp;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        if (!new java.io.File(getDataFolder(), "scenes/example_1v1.json").exists()) {
            saveResource("scenes/example_1v1.json", false);
        }
        BODY_KEY = new NamespacedKey(this, "actor_body");

        PacketBridge.init();
        if (!PacketBridge.isAvailable()) {
            getLogger().severe("Could not hook into Minecraft's packets: " + PacketBridge.failureReason());
            getLogger().severe("MCreator needs Paper 1.21.11. Disabling.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        if (!PacketBridge.hasExtendedMetadata()) {
            getLogger().warning("Crouching and death animations are unavailable on this server build.");
        }

        skins = new SkinCache(this);
        actors = new ActorManager(this);
        recording = new RecordingService(this);
        executor = new ActionExecutor(this);
        scenes = new SceneManager(this, executor);

        actors.start();
        recording.start();
        scenes.start();
        getServer().getPluginManager().registerEvents(new ActorListener(this), this);

        PluginCommand cmd = getCommand("mcreator");
        if (cmd != null) {
            MCreatorCommand handler = new MCreatorCommand(this);
            cmd.setExecutor(handler);
            cmd.setTabCompleter(handler);
        }

        startMcp();
    }

    @Override
    public void onDisable() {
        if (mcp != null) {
            mcp.stop();
        }
        if (scenes != null) {
            scenes.shutdown();
        }
        if (recording != null) {
            recording.shutdown();
        }
        if (actors != null) {
            actors.shutdown();
        }
        if (skins != null) {
            skins.save();
        }
    }

    private void startMcp() {
        if (!getConfig().getBoolean("mcp.enabled", true)) {
            getLogger().info("MCP server disabled in config.");
            return;
        }
        try {
            mcp = new McpServer(this, new McpTools(this));
            mcp.start();
        } catch (Exception e) {
            mcp = null;
            getLogger().severe("Could not start the MCP server: " + e.getMessage()
                    + " (is port " + getConfig().getInt("mcp.port", 8765) + " already in use?)");
        }
    }

    public void reloadEverything() {
        reloadConfig();
        if (mcp != null) {
            mcp.stop();
            mcp = null;
        }
        startMcp();
    }

    public boolean mcpRunning() {
        return mcp != null;
    }

    public SkinCache skins() {
        return skins;
    }

    public ActorManager actors() {
        return actors;
    }

    public RecordingService recording() {
        return recording;
    }

    public ActionExecutor executor() {
        return executor;
    }

    public SceneManager scenes() {
        return scenes;
    }
}
