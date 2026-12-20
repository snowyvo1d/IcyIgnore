package com.icyspicy.icyignore;

import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.UUID;

public final class IcyIgnore extends JavaPlugin {

    private IgnoreManager ignores;
    private MuteManager mutes;
    private ReportStore reportStore;
    private WarnStore warns;
    private HistoryStore history;
    private Messages messages;
    private AutoSanction autoSanction;
    private ChatFilter chatFilter;
    private ChatListener chatListener;
    private ChatHistory chatHistory;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        messages = new Messages(this);
        Exemptions.load(messages.config());
        ignores = new IgnoreManager(this);
        ignores.load();
        mutes = new MuteManager(this);
        mutes.load();
        reportStore = new ReportStore(this);
        reportStore.load();
        warns = new WarnStore(this);
        warns.load();
        history = new HistoryStore(this);
        history.load();
        autoSanction = new AutoSanction(this, mutes, messages, history);
        autoSanction.load();
        chatFilter = new ChatFilter(messages, autoSanction);
        chatHistory = new ChatHistory(messages);

        ReportsCommand reportsCommand = new ReportsCommand(this, messages, reportStore);
        WarnCommand warnCommand = new WarnCommand(warns, history, autoSanction, messages);
        HistoryCommand historyCommand = new HistoryCommand(messages, history, mutes, warns, reportStore, ignores);

        PluginManager pluginManager = getServer().getPluginManager();
        chatListener = new ChatListener(ignores, mutes, messages, chatFilter);
        pluginManager.registerEvents(chatListener, this);
        pluginManager.registerEvents(chatFilter, this);
        pluginManager.registerEvents(chatHistory, this);
        pluginManager.registerEvents(new ContentGuard(mutes, messages, chatFilter), this);
        pluginManager.registerEvents(reportsCommand, this);

        MuteCommand muteCommand = new MuteCommand(mutes, messages, reportStore, history);
        register("ignore", new IgnoreCommand(ignores, messages));
        register("mute", muteCommand);
        register("unmute", muteCommand);
        register("warn", warnCommand);
        register("unwarn", warnCommand);
        register("history", historyCommand);
        register("report", new ReportCommand(this, messages, chatHistory, reportStore));
        register("reports", reportsCommand);
        register("icy", new IcyCommand(messages, this::reloadAll));

        getServer().getScheduler().runTaskTimer(this, this::cleanExpired, 1200L, 1200L);
    }

    @Override
    public void onDisable() {
        if (ignores != null) {
            ignores.saveNow();
        }
        if (mutes != null) {
            mutes.saveNow();
        }
        if (reportStore != null) {
            reportStore.saveNow();
        }
        if (warns != null) {
            warns.saveNow();
        }
        if (history != null) {
            history.saveNow();
        }
        if (autoSanction != null) {
            autoSanction.saveNow();
        }
    }

    private void reloadAll() {
        messages.reload();
        Exemptions.load(messages.config());
        chatFilter.reload();
        chatListener.reload();
    }

    private void cleanExpired() {
        ignores.purgeExpired();
        chatHistory.purge();
        autoSanction.purge();
        long keepDays = messages.config().getLong("report.keep-closed-days", 7L);
        reportStore.purgeClosed(keepDays * 86_400_000L);
        long historyMs = messages.config().getLong("history.keep-days", 90L) * 86_400_000L;
        history.purge(historyMs);
        warns.purge(historyMs);
        for (UUID id : mutes.purgeExpired()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                player.sendMessage(messages.get("mute.ended"));
            }
        }
    }

    private void register(String name, TabExecutor executor) {
        PluginCommand command = getCommand(name);
        if (command != null) {
            command.setExecutor(executor);
        }
    }
}