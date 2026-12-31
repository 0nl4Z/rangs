package pl.rangi;

import io.papermc.paper.chat.ChatRenderer;
import io.papermc.paper.event.player.AsyncChatEvent;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

public final class RangiPlugin extends JavaPlugin implements Listener {
    private record Ranga(String id, String nazwa, TextColor kolor, NamedTextColor nick,
                         String druzyna, List<String> uprawnienia) {
        Component prefiks() {
            return Component.text("[" + nazwa + "] ", kolor);
        }
    }

    private final Map<String, Ranga> rangi = new LinkedHashMap<>();
    private final Map<UUID, PermissionAttachment> uprawnienia = new ConcurrentHashMap<>();
    private final Map<UUID, Ranga> online = new ConcurrentHashMap<>(); // czytane tez z watku czatu
    private File plik;
    private YamlConfiguration gracze;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        wczytajRangi();
        if (rangi.isEmpty()) {
            getLogger().severe("Brak rang w config.yml!");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        plik = new File(getDataFolder(), "gracze.yml");
        gracze = YamlConfiguration.loadConfiguration(plik);
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getOnlinePlayers().forEach(this::zastosuj);
    }

    @Override
    public void onDisable() {
        getServer().getOnlinePlayers().forEach(this::wyczysc);
    }

    private void wczytajRangi() {
        ConfigurationSection sekcja = getConfig().getConfigurationSection("rangi");
        if (sekcja == null) return;
        List<String> ids = new ArrayList<>(sekcja.getKeys(false));
        List<String> suma = new ArrayList<>();
        for (int i = 0; i < ids.size(); i++) {
            String id = ids.get(i);
            ConfigurationSection r = sekcja.getConfigurationSection(id);
            if (r == null) continue;
            // ranga "osobna" ma swoje i nizsze uprawnienia, ale nie przekazuje ich wyzej
            List<String> moje = new ArrayList<>(suma);
            moje.addAll(r.getStringList("uprawnienia"));
            if (!r.getBoolean("osobne", false)) suma = moje;
            TextColor kolor = TextColor.fromHexString(r.getString("kolor", "#AAAAAA"));
            NamedTextColor nick = NamedTextColor.NAMES.value(r.getString("nick", "gray"));
            // TAB sortuje po nazwie druzyny, wiec najwyzsza ranga dostaje najmniejszy numer
            String druzyna = "r" + String.format("%02d", ids.size() - 1 - i);
            rangi.put(id, new Ranga(id, r.getString("nazwa", id),
                    kolor == null ? NamedTextColor.GRAY : kolor,
                    nick == null ? NamedTextColor.GRAY : nick, druzyna, List.copyOf(moje)));
        }
    }

    private Ranga ranga(UUID id) {
        Ranga r = rangi.get(gracze.getString(id.toString(), ""));
        return r != null ? r : rangi.values().iterator().next();
    }

    private void zastosuj(Player p) {
        wyczysc(p);
        Ranga r = ranga(p.getUniqueId());
        online.put(p.getUniqueId(), r);

        PermissionAttachment a = p.addAttachment(this);
        r.uprawnienia().forEach(u -> a.setPermission(u, true));
        uprawnienia.put(p.getUniqueId(), a);
        p.updateCommands();

        p.playerListName(r.prefiks().append(Component.text(p.getName(), r.kolor())));

        Scoreboard tablica = Bukkit.getScoreboardManager().getMainScoreboard();
        Team t = tablica.getTeam(r.druzyna());
        if (t == null) t = tablica.registerNewTeam(r.druzyna());
        t.prefix(r.prefiks());
        t.color(r.nick());
        t.addEntry(p.getName());
    }

    private void wyczysc(Player p) {
        PermissionAttachment a = uprawnienia.remove(p.getUniqueId());
        if (a != null) p.removeAttachment(a);
        Ranga stara = online.remove(p.getUniqueId());
        if (stara != null) {
            Team t = Bukkit.getScoreboardManager().getMainScoreboard().getTeam(stara.druzyna());
            if (t != null) t.removeEntry(p.getName());
        }
    }

    @EventHandler
    public void wejscie(PlayerJoinEvent e) {
        zastosuj(e.getPlayer());
    }

    @EventHandler
    public void wyjscie(PlayerQuitEvent e) {
        wyczysc(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void czat(AsyncChatEvent e) {
        Ranga r = online.get(e.getPlayer().getUniqueId());
        if (r == null) return;
        e.renderer(ChatRenderer.viewerUnaware((gracz, nazwa, wiadomosc) -> r.prefiks()
                .append(Component.text(gracz.getName(), r.kolor()))
                .append(Component.text(": ", NamedTextColor.DARK_GRAY))
                .append(wiadomosc.colorIfAbsent(NamedTextColor.WHITE))));
    }

    @Override
    public boolean onCommand(CommandSender nadawca, Command komenda, String label, String[] args) {
        if (args.length == 1 && args[0].equalsIgnoreCase("lista")) {
            rangi.values().forEach(r -> nadawca.sendMessage(r.prefiks()
                    .append(Component.text(r.id(), NamedTextColor.GRAY))));
            return true;
        }
        if (args.length != 3 || !args[0].equalsIgnoreCase("ustaw")) return false;
        OfflinePlayer cel = Bukkit.getOfflinePlayerIfCached(args[1]);
        Ranga r = rangi.get(args[2].toLowerCase());
        if (cel == null || r == null) {
            nadawca.sendMessage(Component.text("Nieznany gracz lub ranga (/ranga lista).", NamedTextColor.RED));
            return true;
        }
        gracze.set(cel.getUniqueId().toString(), r.id());
        try {
            gracze.save(plik);
        } catch (IOException ex) {
            getLogger().log(Level.SEVERE, "Nie mozna zapisac gracze.yml", ex);
        }
        Player p = cel.getPlayer();
        if (p != null) {
            zastosuj(p);
            p.sendMessage(Component.text("Twoja ranga: ", NamedTextColor.GOLD).append(r.prefiks()));
        }
        nadawca.sendMessage(Component.text("Ustawiono rangę " + r.nazwa() + " dla " + args[1] + ".", NamedTextColor.GREEN));
        return true;
    }
}
