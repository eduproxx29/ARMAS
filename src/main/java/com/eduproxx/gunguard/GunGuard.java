package com.eduproxx.gunguard;

import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.util.*;

public class GunGuard extends JavaPlugin implements Listener, CommandExecutor {

    private static final String LOADOUT_MENU_TITLE = ChatColor.DARK_GRAY + "Armería - Elige tu Clase";
    private static final String CUSTOM_MENU_TITLE = ChatColor.DARK_AQUA + "Personalizar (Máx. 2 Armas)";
    private static final int CAPTURE_SECONDS = 30;
    private static final int MATCH_SECONDS = 600; // 10 minutos

    private NamespacedKey itemKey, projTypeKey, projGunKey, projShooterKey, projOriginX, projOriginY, projOriginZ, blockTypeKey;

    private final Map<UUID, String> selectedAmmo = new HashMap<>();
    private final Map<UUID, Long> weaponCooldown = new HashMap<>();
    private final Map<UUID, Long> grenadeCooldown = new HashMap<>();
    private final Map<UUID, String> playerTeam = new HashMap<>();
    private final Map<UUID, Long> lastDamageTime = new HashMap<>();
    private final Map<UUID, Long> assaultBuffEnd = new HashMap<>();
    private final Map<UUID, CustomLoadout> customDraft = new HashMap<>();
    private final Map<UUID, Location> pos1Map = new HashMap<>();
    private final Map<UUID, Location> pos2Map = new HashMap<>();

    private final Set<Location> loadoutBlocks = new HashSet<>();
    private final List<CapturePoint> capturePoints = new ArrayList<>();
    private final Map<String, Integer> teamScores = new HashMap<>();
    private final Set<UUID> activeGrenades = new HashSet<>();

    private boolean gameWon = false;
    private boolean matchRunning = false;
    private int matchTimeLeft = MATCH_SECONDS;
    private BossBar matchBar;

    private File arenasFile;

    private static class CustomLoadout {
        List<String> weapons = new ArrayList<>();
        String helmet = "helmet";
        String chest = "chest";
        String legs = "legs";
        String boots = "boots";
        boolean shield = false;
    }

    private static class CapturePoint {
        String name;
        Location loc;
        String owner = "NEUTRAL";
        int progress = 0; // 0 a CAPTURE_SECONDS
        String capturingTeam = null;
        BossBar bar;

        CapturePoint(String name, Location loc) {
            this.name = name;
            this.loc = loc;
            this.bar = Bukkit.createBossBar(ChatColor.YELLOW + "Punto " + name + " - Neutral", BarColor.WHITE, BarStyle.SOLID);
            this.bar.setProgress(0.0);
        }
    }

    @Override
    public void onEnable() {
        itemKey = new NamespacedKey(this, "gg_item");
        projTypeKey = new NamespacedKey(this, "gg_proj_type");
        projGunKey = new NamespacedKey(this, "gg_proj_gun");
        projShooterKey = new NamespacedKey(this, "gg_proj_shooter");
        projOriginX = new NamespacedKey(this, "gg_ox");
        projOriginY = new NamespacedKey(this, "gg_oy");
        projOriginZ = new NamespacedKey(this, "gg_oz");
        blockTypeKey = new NamespacedKey(this, "gg_block_type");

        arenasFile = new File(getDataFolder(), "arenas.yml");
        if (!getDataFolder().exists()) getDataFolder().mkdirs();

        for (String t : List.of("ROJO", "AZUL", "VERDE", "AMARILLO")) teamScores.put(t, 0);

        getCommand("gg").setExecutor(this);
        getServer().getPluginManager().registerEvents(this, this);
        startPassiveLoop();
        startCaptureLoop();

        getLogger().info("GunGuard 2.0 activado para Biodibujitos.");
    }

    @Override
    public void onDisable() {
        for (CapturePoint cp : capturePoints) cp.bar.removeAll();
        if (matchBar != null) matchBar.removeAll();
    }

    // =========================================================================
    // 1. COMANDOS (/gg give, pos1, pos2, arena, win, clear, match, team)
    // =========================================================================

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (args.length == 0) {
            sender.sendMessage(ChatColor.GOLD + "[GunGuard] Uso: /gg <give|pos1|pos2|arena|win|clear|match|team>");
            return true;
        }
        String sub = args[0].toLowerCase();
        if (sub.equals("give") && args.length >= 3) {
            Player target = Bukkit.getPlayer(args[1]);
            if (target == null) { sender.sendMessage(ChatColor.RED + "Jugador no encontrado."); return true; }
            int amt = args.length >= 4 ? Math.max(1, parseInt(args[3], 1)) : 1;
            ItemStack item = createGunGuardItem(args[2].toLowerCase(), amt);
            if (item == null) { sender.sendMessage(ChatColor.RED + "Ítem inválido: " + args[2]); return true; }
            target.getInventory().addItem(item);
            sender.sendMessage(ChatColor.GREEN + "[GunGuard] Entregado " + amt + "x " + args[2] + " a " + target.getName());
            return true;
        }
        if (sub.equals("pos1") && sender instanceof Player p) {
            pos1Map.put(p.getUniqueId(), p.getLocation().getBlock().getLocation());
            p.sendMessage(ChatColor.GREEN + "[GunGuard] Posición 1 guardada.");
            return true;
        }
        if (sub.equals("pos2") && sender instanceof Player p) {
            pos2Map.put(p.getUniqueId(), p.getLocation().getBlock().getLocation());
            p.sendMessage(ChatColor.GREEN + "[GunGuard] Posición 2 guardada.");
            return true;
        }
        if (sub.equals("arena") && args.length >= 3) {
            if (args[1].equalsIgnoreCase("save") && sender instanceof Player p) {
                saveArena(p, args[2]);
            } else if (args[1].equalsIgnoreCase("reset")) {
                resetArena(sender, args[2]);
            }
            return true;
        }
        if (sub.equals("match") && args.length >= 2) {
            if (args[1].equalsIgnoreCase("start")) {
                for (String t : List.of("ROJO", "AZUL", "VERDE", "AMARILLO")) teamScores.put(t, 0);
                for (CapturePoint cp : capturePoints) {
                    cp.owner = "NEUTRAL";
                    cp.progress = 0;
                    cp.capturingTeam = null;
                    cp.bar.setProgress(0.0);
                    cp.bar.setTitle(ChatColor.YELLOW + "Punto " + cp.name + " - Neutral");
                    cp.bar.setColor(BarColor.WHITE);
                }
                gameWon = false;
                matchTimeLeft = MATCH_SECONDS;
                matchRunning = true;
                if (matchBar == null) {
                    matchBar = Bukkit.createBossBar(ChatColor.GOLD + "Iniciando partida...", BarColor.YELLOW, BarStyle.SOLID);
                }
                for (Player p : Bukkit.getOnlinePlayers()) matchBar.addPlayer(p);
                Bukkit.broadcastMessage(ChatColor.GREEN + "[GunGuard] ¡Comienza la partida de 10 minutos! El equipo con más puntos gana.");
                return true;
            }
            if (args[1].equalsIgnoreCase("stop")) {
                endMatchByTime();
                return true;
            }
        }
        if (sub.equals("team") && args.length >= 2) {
            if (args[1].equalsIgnoreCase("remove") && args.length >= 3) {
                if (args[2].equals("@a")) {
                    playerTeam.clear();
                    sender.sendMessage(ChatColor.GREEN + "[GunGuard] Todos los jugadores quedaron sin equipo.");
                } else {
                    Player target = Bukkit.getPlayer(args[2]);
                    if (target != null) {
                        playerTeam.remove(target.getUniqueId());
                        sender.sendMessage(ChatColor.GREEN + "[GunGuard] " + target.getName() + " ya no tiene equipo.");
                    } else {
                        sender.sendMessage(ChatColor.RED + "Jugador no encontrado.");
                    }
                }
                return true;
            }
            if (args.length >= 3) {
                Player target = Bukkit.getPlayer(args[1]);
                if (target == null) { sender.sendMessage(ChatColor.RED + "Jugador no encontrado."); return true; }
                String team = args[2].toUpperCase();
                playerTeam.put(target.getUniqueId(), team);
                sender.sendMessage(ChatColor.GREEN + "[GunGuard] " + target.getName() + " asignado al equipo " + team + ".");
                return true;
            }
        }
        if (sub.equals("win") && args.length >= 2) {
            announceWinner(args[1].toUpperCase());
            return true;
        }
        if (sub.equals("clear")) {
            Collection<? extends Player> targets = (args.length >= 2 && args[1].equals("@a"))
                    ? Bukkit.getOnlinePlayers()
                    : (args.length >= 2 && Bukkit.getPlayer(args[1]) != null ? List.of(Bukkit.getPlayer(args[1])) : List.of());
            for (Player p : targets) {
                p.getInventory().clear();
                p.getInventory().setArmorContents(null);
                p.getInventory().setItemInOffHand(null);
                resetPlayerAttributes(p);
            }
            sender.sendMessage(ChatColor.GREEN + "[GunGuard] Equipamiento limpiado.");
            return true;
        }
        return true;
    }

    private void endMatchByTime() {
        matchRunning = false;
        if (matchBar != null) matchBar.removeAll();

        String winner = "EMPATE";
        int maxScore = -1;
        boolean tie = false;

        for (Map.Entry<String, Integer> entry : teamScores.entrySet()) {
            if (entry.getValue() > maxScore) {
                maxScore = entry.getValue();
                winner = entry.getKey();
                tie = false;
            } else if (entry.getValue() == maxScore && maxScore > 0) {
                tie = true;
            }
        }

        if (maxScore <= 0 || tie) {
            gameWon = true;
            Bukkit.broadcastMessage(ChatColor.GOLD + "=====================================");
            Bukkit.broadcastMessage(ChatColor.YELLOW + "" + ChatColor.BOLD + "¡EMPATE! Ningún equipo superó " + Math.max(0, maxScore) + " puntos.");
            Bukkit.broadcastMessage(ChatColor.GOLD + "=====================================");
            for (Player p : Bukkit.getOnlinePlayers()) {
                p.sendTitle(ChatColor.YELLOW + "¡EMPATE!", ChatColor.WHITE + "Puntaje máximo: " + Math.max(0, maxScore), 10, 80, 20);
                p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 1.0f);
            }
        } else {
            announceWinner(winner);
        }

        for (CapturePoint cp : capturePoints) {
            cp.owner = "NEUTRAL";
            cp.progress = 0;
            cp.capturingTeam = null;
            cp.bar.setProgress(0.0);
            cp.bar.setTitle(ChatColor.YELLOW + "Punto " + cp.name + " - Neutral");
            cp.bar.setColor(BarColor.WHITE);
        }
    }

    private void announceWinner(String team) {
        gameWon = true;
        matchRunning = false;
        if (matchBar != null) matchBar.removeAll();
        Bukkit.broadcastMessage(ChatColor.GOLD + "=====================================");
        Bukkit.broadcastMessage(ChatColor.GREEN + "" + ChatColor.BOLD + "¡EL EQUIPO " + team + " HA GANADO LA PARTIDA!");
        Bukkit.broadcastMessage(ChatColor.GOLD + "=====================================");
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.sendTitle(ChatColor.GOLD + "¡VICTORIA!", ChatColor.YELLOW + "Equipo " + team, 10, 80, 20);
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 1.0f);
            p.getWorld().spawn(p.getLocation().add(0, 2, 0), Firework.class);
        }
    }

    // =========================================================================
    // 2. CREACIÓN DE ÍTEMS (ARMAS, BALAS, GRANADAS, ARMADURAS, BLOQUES)
    // =========================================================================

    private ItemStack createGunGuardItem(String id, int amt) {
        return switch (id) {
            case "pistol" -> make(Material.IRON_HOE, amt, id, ChatColor.WHITE + "Pistola Táctica", "Balas: Estándar / Aturdidora", "0-13 blq: 3.0 cor. | Lejos: 1.6 cor.");
            case "smg" -> make(Material.STONE_HOE, amt, id, ChatColor.YELLOW + "Subfusil (SMG)", "Balas: Estándar / Aturdidora", "0-8 blq: 2.0 cor. | Lejos: 0.8 cor.");
            case "shotgun" -> make(Material.GOLDEN_HOE, amt, id, ChatColor.GOLD + "Escopeta Antitanque", "Balas: Solo Estándar (5 perdigones)", "Desgasta escudo (+18) y armadura (+8)");
            case "sniper" -> make(Material.DIAMOND_HOE, amt, id, ChatColor.AQUA + "Francotirador", "Balas: Estándar / Instakill", "Sin caída | Mantén Shift: Zoom");
            case "rocket_launcher" -> make(Material.CROSSBOW, amt, id, ChatColor.DARK_RED + "Lanzacohetes", "Munición: rocket_ammo", "Área 4 blq | Rompe coberturas y escudos");

            case "bullet_std" -> make(Material.IRON_NUGGET, amt, id, ChatColor.WHITE + "Bala Estándar");
            case "bullet_stun" -> make(Material.GOLD_NUGGET, amt, id, ChatColor.YELLOW + "Bala Aturdidora");
            case "bullet_insta" -> make(Material.PRISMARINE_CRYSTALS, amt, id, ChatColor.AQUA + "Bala Instakill");
            case "rocket_ammo" -> make(Material.FIREWORK_ROCKET, amt, id, ChatColor.RED + "Cohete de Asedio");

            case "grenade_frag" -> make(Material.SPLASH_POTION, amt, id, ChatColor.RED + "Granada Fragmentación", "Máx. 5 cor. + desgaste escudo/armadura");
            case "grenade_slow" -> make(Material.SPLASH_POTION, amt, id, ChatColor.BLUE + "Granada Ralentizadora", "Aplica Lentitud en área");
            case "grenade_poison" -> make(Material.SPLASH_POTION, amt, id, ChatColor.DARK_GREEN + "Granada de Veneno", "Aplica Veneno II en área a enemigos");
            case "grenade_heal" -> make(Material.SPLASH_POTION, amt, id, ChatColor.GREEN + "Granada Curativa", "Cura aliados en el radio");
            case "grenade_recon" -> make(Material.SPLASH_POTION, amt, id, ChatColor.AQUA + "Granada Reconocimiento", "Revela enemigos (Glowing 8s)");

            case "shield" -> make(Material.SHIELD, amt, id, ChatColor.BLUE + "Escudo Antibalas", "Protege de disparos | Se desgasta con Escopeta/Granadas");

            // Set Antibalas
            case "helmet" -> make(Material.NETHERITE_HELMET, amt, id, ChatColor.BLUE + "Casco Antibalas", ChatColor.GREEN + "+10% reducción balas", ChatColor.RED + "-5% velocidad");
            case "chest" -> make(Material.NETHERITE_CHESTPLATE, amt, id, ChatColor.BLUE + "Pechera Antibalas", ChatColor.GREEN + "+10% reducción balas", ChatColor.RED + "-5% velocidad");
            case "legs" -> make(Material.NETHERITE_LEGGINGS, amt, id, ChatColor.BLUE + "Pantalones Antibalas", ChatColor.GREEN + "+10% reducción balas", ChatColor.RED + "-5% velocidad");
            case "boots" -> make(Material.NETHERITE_BOOTS, amt, id, ChatColor.BLUE + "Botas Antibalas", ChatColor.GREEN + "+10% reducción balas", ChatColor.RED + "-5% velocidad");

            // Cascos con Trade-off
            case "helmet_crit" -> make(Material.GOLDEN_HELMET, amt, id, ChatColor.GOLD + "Casco Francotirador", ChatColor.GREEN + "+20% daño Sniper/Pistola", ChatColor.RED + "-2 corazones vida máx.");
            case "helmet_vision" -> make(Material.IRON_HELMET, amt, id, ChatColor.AQUA + "Casco Táctico", ChatColor.GREEN + "Visión Nocturna + Alerta 12 blq", ChatColor.RED + "+15% daño de explosiones");
            case "helmet_medic" -> make(Material.LEATHER_HELMET, amt, id, ChatColor.GREEN + "Casco Médico", ChatColor.GREEN + "+25% curación grenade_heal", ChatColor.RED + "-15% daño en armas");
            case "helmet_visor" -> make(Material.CHAINMAIL_HELMET, amt, id, ChatColor.WHITE + "Casco Anti-Flash", ChatColor.GREEN + "Inmune a Ceguera/Aturdimiento", ChatColor.RED + "-10% velocidad");

            // Chalecos con Trade-off
            case "chest_dmg" -> make(Material.GOLDEN_CHESTPLATE, amt, id, ChatColor.RED + "Chaleco Artillero", ChatColor.GREEN + "+25% daño Escopeta/Lanzacohetes", ChatColor.RED + "+20% cooldown armas/granadas");
            case "chest_quick" -> make(Material.IRON_CHESTPLATE, amt, id, ChatColor.YELLOW + "Chaleco Recarga", ChatColor.GREEN + "-25% cooldown armas/granadas", ChatColor.RED + "+15% daño recibido por balas");
            case "chest_regen" -> make(Material.LEATHER_CHESTPLATE, amt, id, ChatColor.GREEN + "Chaleco Regeneración", ChatColor.GREEN + "Regen I tras 5s sin daño", ChatColor.RED + "-1 cor. vida y -10% velocidad");
            case "chest_blast" -> make(Material.CHAINMAIL_CHESTPLATE, amt, id, ChatColor.DARK_GRAY + "Chaleco Anti-Explosivos", ChatColor.GREEN + "-50% daño explosiones", ChatColor.RED + "+20% daño de SMG/Pistola");

            // Pantalones con Trade-off
            case "legs_assault" -> make(Material.GOLDEN_LEGGINGS, amt, id, ChatColor.RED + "Pantalones Asalto", ChatColor.GREEN + "Kill: Velocidad II +15% daño (4s)", ChatColor.RED + "Desactiva Escudo Antibalas");
            case "legs_ammo" -> make(Material.IRON_LEGGINGS, amt, id, ChatColor.YELLOW + "Pantalones Bandolera", ChatColor.GREEN + "20% no gastar munición", ChatColor.RED + "-10% velocidad");
            case "legs_stealth" -> make(Material.LEATHER_LEGGINGS, amt, id, ChatColor.DARK_GRAY + "Pantalones Sigilo", ChatColor.GREEN + "Shift: invisible a Recon", ChatColor.RED + "-20% daño Escopeta/Cohetes");

            // Botas con Trade-off
            case "boots_speed" -> make(Material.IRON_BOOTS, amt, id, ChatColor.AQUA + "Botas Velocidad", ChatColor.GREEN + "Velocidad I pasiva", ChatColor.RED + "-1 cor. vida máx.");
            case "boots_jump" -> make(Material.GOLDEN_BOOTS, amt, id, ChatColor.YELLOW + "Botas Agilidad", ChatColor.GREEN + "Salto II + menos daño caída", ChatColor.RED + "+15% daño recibido de Escopeta");
            case "boots_ghost" -> make(Material.LEATHER_BOOTS, amt, id, ChatColor.WHITE + "Botas Fantasma", ChatColor.GREEN + "Sin daño caída / resiste Slow", ChatColor.RED + "-10% daño en armas");

            // Bloques
            case "loadout_block" -> make(Material.SMITHING_TABLE, amt, id, ChatColor.GOLD + "" + ChatColor.BOLD + "Bloque de Armería", "Colócalo para elegir clases/presets");
            case "capture_block" -> make(Material.BEACON, amt, id, ChatColor.AQUA + "" + ChatColor.BOLD + "Punto de Captura (30s)", "Colócalo en la arena");
            case "wand" -> make(Material.BLAZE_ROD, amt, id, ChatColor.LIGHT_PURPLE + "Varita de Arena", "Clic izq: pos1 | Clic der: pos2");
            default -> null;
        };
    }

    private ItemStack make(Material mat, int amt, String id, String name, String... lore) {
        ItemStack is = new ItemStack(mat, amt);
        ItemMeta meta = is.getItemMeta();
        meta.setDisplayName(name);
        if (lore.length > 0) meta.setLore(Arrays.asList(lore));
        meta.getPersistentDataContainer().set(itemKey, PersistentDataType.STRING, id);
        is.setItemMeta(meta);
        return is;
    }

    private String getItemId(ItemStack is) {
        if (is == null || !is.hasItemMeta()) return null;
        return is.getItemMeta().getPersistentDataContainer().get(itemKey, PersistentDataType.STRING);
    }

    // =========================================================================
    // 3. INTERACCIÓN CON ARMAS, GRANADAS, BLOQUE DE ARMERÍA Y VARITA
    // =========================================================================

    @EventHandler
    public void onPlayerInteract(PlayerInteractEvent event) {
        Player p = event.getPlayer();
        Action act = event.getAction();
        ItemStack hand = p.getInventory().getItemInMainHand();
        String id = getItemId(hand);

        // Clic derecho en Bloque de Armería
        if (act == Action.RIGHT_CLICK_BLOCK && event.getClickedBlock() != null) {
            if (loadoutBlocks.contains(event.getClickedBlock().getLocation())) {
                event.setCancelled(true);
                openLoadoutMenu(p);
                return;
            }
        }

        if (id == null) return;

        // Varita de arena
        if (id.equals("wand") && event.getClickedBlock() != null) {
            event.setCancelled(true);
            if (act == Action.LEFT_CLICK_BLOCK) {
                pos1Map.put(p.getUniqueId(), event.getClickedBlock().getLocation());
                p.sendMessage(ChatColor.GREEN + "[GunGuard] pos1 fijada.");
            } else if (act == Action.RIGHT_CLICK_BLOCK) {
                pos2Map.put(p.getUniqueId(), event.getClickedBlock().getLocation());
                p.sendMessage(ChatColor.GREEN + "[GunGuard] pos2 fijada.");
            }
            return;
        }

        if (act != Action.RIGHT_CLICK_AIR && act != Action.RIGHT_CLICK_BLOCK) return;

        // Granada
        if (id.startsWith("grenade_")) {
            event.setCancelled(true);
            throwGrenade(p, hand, id);
            return;
        }

        // Armas de fuego
        if (id.equals("pistol") || id.equals("smg") || id.equals("shotgun") || id.equals("sniper") || id.equals("rocket_launcher")) {
            event.setCancelled(true);
            if (p.isSneaking() && !id.equals("rocket_launcher")) {
                cycleAmmo(p, id);
            } else {
                fireWeapon(p, id);
            }
        }
    }

    @EventHandler
    public void onBlockPlace(BlockPlaceEvent event) {
        String id = getItemId(event.getItemInHand());
        if (id == null) return;
        Location loc = event.getBlockPlaced().getLocation();
        if (id.equals("loadout_block")) {
            loadoutBlocks.add(loc);
            event.getPlayer().sendMessage(ChatColor.GREEN + "[GunGuard] Bloque de Armería colocado.");
        } else if (id.equals("capture_block")) {
            String name = String.valueOf((char) ('A' + capturePoints.size()));
            capturePoints.add(new CapturePoint(name, loc));
            event.getPlayer().sendMessage(ChatColor.AQUA + "[GunGuard] Punto de Captura " + name + " (30s) creado.");
        }
    }

    @EventHandler
    public void onBlockBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        if (isProtectedBlock(block) && event.getPlayer().getGameMode() != GameMode.CREATIVE) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(ChatColor.RED + "[GunGuard] No puedes romper un Punto de Captura o Bloque de Armería.");
            return;
        }

        Location loc = block.getLocation();
        loadoutBlocks.remove(loc);
        capturePoints.removeIf(cp -> {
            if (cp.loc.equals(loc)) {
                cp.bar.removeAll();
                event.getPlayer().sendMessage(ChatColor.RED + "[GunGuard] Punto de Captura " + cp.name + " eliminado.");
                return true;
            }
            return false;
        });
    }

    // Protege los Puntos de Captura y Bloques de Armería de explosiones
    @EventHandler
    public void onEntityExplode(EntityExplodeEvent event) {
        event.blockList().removeIf(this::isProtectedBlock);
    }

    @EventHandler
    public void onBlockExplode(BlockExplodeEvent event) {
        event.blockList().removeIf(this::isProtectedBlock);
    }

    private boolean isProtectedBlock(Block block) {
        Location loc = block.getLocation();
        if (loadoutBlocks.contains(loc)) return true;
        for (CapturePoint cp : capturePoints) {
            if (cp.loc.equals(loc)) return true;
        }
        return false;
    }

    private void cycleAmmo(Player p, String gunId) {
        List<String> allowed = getAllowedAmmo(gunId);
        if (allowed.size() <= 1) {
            p.spigot().sendMessage(ChatMessageType.ACTION_BAR, new TextComponent(ChatColor.GRAY + "Esta arma solo usa Bala Estándar."));
            return;
        }
        String cur = selectedAmmo.getOrDefault(p.getUniqueId(), allowed.get(0));
        int idx = allowed.indexOf(cur);
        String next = allowed.get((idx + 1) % allowed.size());
        selectedAmmo.put(p.getUniqueId(), next);
        p.spigot().sendMessage(ChatMessageType.ACTION_BAR, new TextComponent(ChatColor.YELLOW + "Munición: " + ammoName(next)));
        p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.8f, 1.4f);
    }

    private List<String> getAllowedAmmo(String gunId) {
        return switch (gunId) {
            case "pistol", "smg" -> List.of("bullet_std", "bullet_stun");
            case "sniper" -> List.of("bullet_std", "bullet_insta");
            case "shotgun" -> List.of("bullet_std");
            default -> List.of("rocket_ammo");
        };
    }

    private String ammoName(String ammo) {
        return switch (ammo) {
            case "bullet_stun" -> "Aturdidora";
            case "bullet_insta" -> "Instakill";
            case "rocket_ammo" -> "Cohete";
            default -> "Estándar";
        };
    }

    private void fireWeapon(Player p, String gunId) {
        long now = System.currentTimeMillis();
        long baseCd = switch (gunId) {
            case "smg" -> 180L;
            case "pistol" -> 420L;
            case "shotgun" -> 900L;
            case "sniper" -> 1400L;
            case "rocket_launcher" -> 4500L;
            default -> 500L;
        };
        double cdMult = getCooldownMultiplier(p);
        long cd = (long) (baseCd * cdMult);
        if (now - weaponCooldown.getOrDefault(p.getUniqueId(), 0L) < cd) return;

        List<String> allowed = getAllowedAmmo(gunId);
        String ammo = selectedAmmo.getOrDefault(p.getUniqueId(), allowed.get(0));
        if (!allowed.contains(ammo)) {
            ammo = allowed.get(0);
            selectedAmmo.put(p.getUniqueId(), ammo);
        }

        // Consumir munición (Bandolera: 20% probabilidad de no gastar)
        if (p.getGameMode() != GameMode.CREATIVE) {
            boolean savedByBandolier = hasArmor(p, "legs_ammo") && Math.random() < 0.20;
            if (!savedByBandolier && !consumeAmmo(p, ammo)) {
                p.spigot().sendMessage(ChatMessageType.ACTION_BAR, new TextComponent(ChatColor.RED + "Sin munición: " + ammoName(ammo)));
                p.playSound(p.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 0.8f, 1.5f);
                return;
            }
        }
        weaponCooldown.put(p.getUniqueId(), now);

        Location origin = p.getEyeLocation();
        Vector dir = origin.getDirection().normalize();

        if (gunId.equals("rocket_launcher")) {
            SmallFireball fb = p.launchProjectile(SmallFireball.class, dir.multiply(1.8));
            fb.setIsIncendiary(false);
            tagProjectile(fb, "rocket_ammo", gunId, p, origin);
            p.getWorld().playSound(origin, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 1.2f, 0.7f);
            return;
        }

        if (gunId.equals("shotgun")) {
            for (int i = 0; i < 5; i++) {
                Vector spread = dir.clone().add(new Vector(
                        (Math.random() - 0.5) * 0.16,
                        (Math.random() - 0.5) * 0.12,
                        (Math.random() - 0.5) * 0.16)).normalize().multiply(2.8);
                Snowball sb = p.launchProjectile(Snowball.class, spread);
                tagProjectile(sb, ammo, gunId, p, origin);
            }
            p.getWorld().playSound(origin, Sound.ENTITY_GENERIC_EXPLODE, 0.6f, 1.6f);
        } else {
            double speed = gunId.equals("sniper") ? 4.2 : 3.2;
            Snowball sb = p.launchProjectile(Snowball.class, dir.multiply(speed));
            tagProjectile(sb, ammo, gunId, p, origin);
            p.getWorld().playSound(origin, gunId.equals("sniper") ? Sound.ENTITY_LIGHTNING_BOLT_THUNDER : Sound.ENTITY_FIREWORK_ROCKET_BLAST, 0.7f, gunId.equals("sniper") ? 1.8f : 1.5f);
        }
    }

    private void tagProjectile(Projectile proj, String ammo, String gunId, Player shooter, Location origin) {
        PersistentDataContainer pdc = proj.getPersistentDataContainer();
        pdc.set(projTypeKey, PersistentDataType.STRING, ammo);
        pdc.set(projGunKey, PersistentDataType.STRING, gunId);
        pdc.set(projShooterKey, PersistentDataType.STRING, shooter.getUniqueId().toString());
        pdc.set(projOriginX, PersistentDataType.DOUBLE, origin.getX());
        pdc.set(projOriginY, PersistentDataType.DOUBLE, origin.getY());
        pdc.set(projOriginZ, PersistentDataType.DOUBLE, origin.getZ());
    }

    // =========================================================================
    // 4. IMPACTO DE BALAS, COHETES Y GRANADAS (SIN REBOTE + DAÑO LIMPIO)
    // =========================================================================

    @EventHandler
    public void onProjectileHit(ProjectileHitEvent event) {
        Projectile proj = event.getEntity();
        PersistentDataContainer pdc = proj.getPersistentDataContainer();
        String ammo = pdc.get(projTypeKey, PersistentDataType.STRING);
        if (ammo == null) return;

        // Granadas: remover inmediatamente en el primer impacto para evitar rebote
        if (ammo.startsWith("grenade_")) {
            if (!activeGrenades.remove(proj.getUniqueId())) return;
            Location loc = proj.getLocation();
            proj.remove();
            UUID shooterId = UUID.fromString(pdc.get(projShooterKey, PersistentDataType.STRING));
            executeGrenade(ammo, loc, shooterId);
            return;
        }

        // Cohete del lanzacohetes
        if (ammo.equals("rocket_ammo")) {
            Location loc = proj.getLocation();
            proj.remove();
            UUID shooterId = UUID.fromString(pdc.get(projShooterKey, PersistentDataType.STRING));
            Player shooter = Bukkit.getPlayer(shooterId);
            loc.getWorld().spawnParticle(Particle.EXPLOSION_EMITTER, loc, 1);
            loc.getWorld().playSound(loc, Sound.ENTITY_GENERIC_EXPLODE, 1.3f, 0.8f);
            loc.getWorld().createExplosion(loc, 2.2f, false, true);
            applyAreaExplosionDamage(loc, 4.0, 13.0, 4.0, shooter, 35, 20);
            return;
        }

        // Balas
        if (!(event.getHitEntity() instanceof Player victim)) return;
        String gunId = pdc.get(projGunKey, PersistentDataType.STRING);
        UUID shooterId = UUID.fromString(pdc.get(projShooterKey, PersistentDataType.STRING));
        Player shooter = Bukkit.getPlayer(shooterId);
        if (shooter == null || shooter.equals(victim)) return;

        lastDamageTime.put(victim.getUniqueId(), System.currentTimeMillis());

        // Bala Aturdidora
        if (ammo.equals("bullet_stun")) {
            if (!hasArmor(victim, "helmet_visor")) {
                victim.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 60, 0));
            }
            int slowDur = hasArmor(victim, "boots_ghost") ? 20 : 60;
            victim.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, slowDur, 2));
            applyCleanDamage(victim, shooter, 1.0);
            return;
        }

        // Escudo Antibalas activo
        boolean blocking = victim.isBlocking() && hasShield(victim) && !hasArmor(victim, "legs_assault");
        if (blocking) {
            if (gunId.equals("shotgun")) {
                damageShield(victim, 18);
                victim.setCooldown(Material.SHIELD, 40);
                victim.setVelocity(shooter.getLocation().getDirection().multiply(0.45).setY(0.15));
            } else {
                damageShield(victim, ammo.equals("bullet_insta") ? 45 : 6);
                victim.playSound(victim.getLocation(), Sound.ITEM_SHIELD_BLOCK, 1.0f, 1.0f);
                return;
            }
        }

        // Calcular daño base + distancia reducida
        Location origin = new Location(victim.getWorld(),
                pdc.getOrDefault(projOriginX, PersistentDataType.DOUBLE, victim.getX()),
                pdc.getOrDefault(projOriginY, PersistentDataType.DOUBLE, victim.getY()),
                pdc.getOrDefault(projOriginZ, PersistentDataType.DOUBLE, victim.getZ()));
        double dist = origin.distance(victim.getLocation());

        double baseDmg = switch (gunId) {
            case "pistol" -> 6.0;    // 3.0 cor
            case "smg" -> 4.0;       // 2.0 cor
            case "shotgun" -> 3.2;   // 1.6 cor x 5 perdigones = 8.0 cor
            case "sniper" -> ammo.equals("bullet_insta") ? 20.0 : 12.0;
            default -> 4.0;
        };

        double falloff = 1.0;
        if (gunId.equals("shotgun")) {
            if (dist > 13) falloff = 0.25;
            else if (dist > 5) falloff = 0.50;
            damageArmorPieces(victim, 8);
        } else if (gunId.equals("smg")) {
            if (dist > 16) falloff = 0.40;
            else if (dist > 8) falloff = 0.70;
        } else if (gunId.equals("pistol")) {
            if (dist > 22) falloff = 0.55;
            else if (dist > 13) falloff = 0.75;
        }

        double dmg = baseDmg * falloff;

        // Bonos/penalizaciones de daño del atacante
        dmg *= getAttackerDamageMultiplier(shooter, gunId);

        // Reducción/vulnerabilidad de armadura del defensor (sin doble reducción de Netherite)
        dmg *= getDefenderBulletMultiplier(victim, gunId);

        applyCleanDamage(victim, shooter, dmg);
    }

    private void executeGrenade(String type, Location loc, UUID shooterId) {
        Player shooter = Bukkit.getPlayer(shooterId);
        World w = loc.getWorld();
        switch (type) {
            case "grenade_frag" -> {
                w.spawnParticle(Particle.EXPLOSION_EMITTER, loc, 1);
                w.playSound(loc, Sound.ENTITY_GENERIC_EXPLODE, 1.2f, 1.0f);
                w.createExplosion(loc, 2.0f, false, true);
                applyAreaExplosionDamage(loc, 5.0, 10.0, 4.0, shooter, 30, 15);
            }
            case "grenade_slow" -> {
                w.spawnParticle(Particle.CLOUD, loc, 40, 2.5, 0.5, 2.5, 0.05);
                w.playSound(loc, Sound.BLOCK_GLASS_BREAK, 1.0f, 0.8f);
                for (Player p : w.getPlayers()) {
                    if (p.getLocation().distanceSquared(loc) <= 25) {
                        int dur = hasArmor(p, "boots_ghost") ? 40 : 120;
                        p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, dur, 2));
                    }
                }
            }
            case "grenade_poison" -> {
                w.spawnParticle(Particle.HAPPY_VILLAGER, loc, 45, 2.5, 0.8, 2.5, 0.05);
                w.playSound(loc, Sound.ENTITY_SPLASH_POTION_BREAK, 1.0f, 0.9f);
                for (Player p : w.getPlayers()) {
                    if (p.getLocation().distanceSquared(loc) <= 25 && (shooter == null || !isSameTeam(shooter, p))) {
                        p.addPotionEffect(new PotionEffect(PotionEffectType.POISON, 120, 1));
                    }
                }
            }
            case "grenade_heal" -> {
                w.spawnParticle(Particle.HEART, loc, 25, 2.5, 0.8, 2.5, 0.05);
                w.playSound(loc, Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1.5f);
                for (Player p : w.getPlayers()) {
                    if (p.getLocation().distanceSquared(loc) <= 25 && (shooter == null || isSameTeam(shooter, p) || p.equals(shooter))) {
                        double heal = hasArmor(p, "helmet_medic") ? 7.5 : 6.0;
                        AttributeInstance max = p.getAttribute(Attribute.MAX_HEALTH);
                        if (max != null) p.setHealth(Math.min(max.getBaseValue(), p.getHealth() + heal));
                    }
                }
            }
            case "grenade_recon" -> {
                w.spawnParticle(Particle.END_ROD, loc, 40, 3.0, 1.0, 3.0, 0.05);
                w.playSound(loc, Sound.BLOCK_NOTE_BLOCK_CHIME, 1.2f, 1.8f);
                for (Player p : w.getPlayers()) {
                    if (p.getLocation().distanceSquared(loc) <= 100 && (shooter == null || !p.equals(shooter))) {
                        if (p.isSneaking() && hasArmor(p, "legs_stealth")) continue;
                        p.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, 160, 0));
                        p.spigot().sendMessage(ChatMessageType.ACTION_BAR, new TextComponent(ChatColor.AQUA + "¡Has sido revelado por un sensor!"));
                    }
                }
            }
        }
    }

    private void throwGrenade(Player p, ItemStack hand, String id) {
        long now = System.currentTimeMillis();
        long cd = (long) (1500L * getCooldownMultiplier(p));
        if (now - grenadeCooldown.getOrDefault(p.getUniqueId(), 0L) < cd) return;
        grenadeCooldown.put(p.getUniqueId(), now);

        if (p.getGameMode() != GameMode.CREATIVE) {
            if (hand.getAmount() > 1) hand.setAmount(hand.getAmount() - 1);
            else p.getInventory().setItemInMainHand(null);
        }
        ThrownPotion tp = p.launchProjectile(ThrownPotion.class, p.getEyeLocation().getDirection().multiply(1.4));
        tagProjectile(tp, id, id, p, p.getEyeLocation());
        activeGrenades.add(tp.getUniqueId());
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_EGG_THROW, 1.0f, 0.9f);
    }

    // Cancelar daño vanilla de explosión (nosotros aplicamos el daño exacto)
    @EventHandler
    public void onExplosionDamage(EntityDamageEvent event) {
        if (event.getCause() == EntityDamageEvent.DamageCause.BLOCK_EXPLOSION) {
            event.setCancelled(true);
        }
    }

    private void applyAreaExplosionDamage(Location loc, double radius, double centerDmg, double edgeDmg, Player shooter, int shieldDmg, int armorDmg) {
        for (Player victim : loc.getWorld().getPlayers()) {
            double dist = victim.getLocation().distance(loc);
            if (dist > radius) continue;
            double ratio = 1.0 - (dist / radius);
            double dmg = edgeDmg + (centerDmg - edgeDmg) * ratio;

            if (hasArmor(victim, "chest_blast")) dmg *= 0.5;
            if (hasArmor(victim, "helmet_vision")) dmg *= 1.15;
            if (shooter != null && hasArmor(shooter, "chest_dmg")) dmg *= 1.25;

            if (hasShield(victim)) damageShield(victim, shieldDmg);
            damageArmorPieces(victim, armorDmg);
            lastDamageTime.put(victim.getUniqueId(), System.currentTimeMillis());
            applyCleanDamage(victim, shooter, dmg);
        }
    }

    private void applyCleanDamage(Player victim, Player shooter, double dmg) {
        if (victim.getGameMode() == GameMode.CREATIVE || victim.getGameMode() == GameMode.SPECTATOR) return;
        double newHp = Math.max(0.0, victim.getHealth() - Math.max(0.5, dmg));
        victim.playHurtAnimation(0);
        victim.setHealth(newHp);
        if (newHp <= 0 && shooter != null && hasArmor(shooter, "legs_assault")) {
            shooter.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 80, 1));
            assaultBuffEnd.put(shooter.getUniqueId(), System.currentTimeMillis() + 4000L);
        }
    }

    // =========================================================================
    // 5. BLOQUE DE ARMERÍA (5 PRESETS + SELECTOR PERSONALIZADO MÁX 2 ARMAS)
    // =========================================================================

    private void openLoadoutMenu(Player p) {
        Inventory inv = Bukkit.createInventory(null, 27, LOADOUT_MENU_TITLE);
        inv.setItem(10, make(Material.DIAMOND_HOE, 1, "preset_sniper", ChatColor.AQUA + "" + ChatColor.BOLD + "Preset: Sniper", "Francotirador + Pistola", "Casco Crit + Recarga + Sigilo + Velocidad"));
        inv.setItem(11, make(Material.GOLDEN_HOE, 1, "preset_shotgun", ChatColor.GOLD + "" + ChatColor.BOLD + "Preset: Escopetero", "Escopeta + SMG + Escudo", "Anti-Flash + Artillero + Antibalas + Agilidad"));
        inv.setItem(12, make(Material.CROSSBOW, 1, "preset_grenadier", ChatColor.RED + "" + ChatColor.BOLD + "Preset: Granadero", "Lanzacohetes + SMG", "Táctico + Anti-Explosivos + Bandolera + Fantasma"));
        inv.setItem(13, make(Material.NETHERITE_CHESTPLATE, 1, "preset_tank", ChatColor.BLUE + "" + ChatColor.BOLD + "Preset: Tanque", "Escopeta + Pistola + Escudo", "Set Antibalas Completo (-40% daño, -20% vel.)"));
        inv.setItem(14, make(Material.GOLDEN_APPLE, 1, "preset_medic", ChatColor.GREEN + "" + ChatColor.BOLD + "Preset: Médico", "SMG + Pistola", "Médico + Regeneración + Antibalas + Velocidad"));
        inv.setItem(16, make(Material.ANVIL, 1, "open_custom", ChatColor.LIGHT_PURPLE + "" + ChatColor.BOLD + "Personalizar Clase", "Elige máx. 2 armas y tu armadura"));
        p.openInventory(inv);
    }

    private void openCustomMenu(Player p) {
        CustomLoadout draft = customDraft.computeIfAbsent(p.getUniqueId(), k -> new CustomLoadout());
        Inventory inv = Bukkit.createInventory(null, 54, CUSTOM_MENU_TITLE);

        // Fila 0: Armas (máx 2)
        String[] guns = {"pistol", "smg", "shotgun", "sniper", "rocket_launcher"};
        for (int i = 0; i < guns.length; i++) {
            ItemStack item = createGunGuardItem(guns[i], 1);
            if (draft.weapons.contains(guns[i])) {
                ItemMeta m = item.getItemMeta();
                m.setDisplayName(ChatColor.GREEN + "[ELEGIDA] " + m.getDisplayName());
                item.setItemMeta(m);
            }
            inv.setItem(i, item);
        }
        inv.setItem(8, make(draft.shield ? Material.LIME_CONCRETE : Material.SHIELD, 1, "toggle_shield",
                draft.shield ? ChatColor.GREEN + "Escudo: SÍ" : ChatColor.GRAY + "Escudo: NO"));

        // Fila 1: Cascos
        String[] helmets = {"helmet", "helmet_crit", "helmet_vision", "helmet_medic", "helmet_visor"};
        for (int i = 0; i < helmets.length; i++) inv.setItem(9 + i, markSelected(helmets[i], draft.helmet));

        // Fila 2: Chalecos
        String[] chests = {"chest", "chest_dmg", "chest_quick", "chest_regen", "chest_blast"};
        for (int i = 0; i < chests.length; i++) inv.setItem(18 + i, markSelected(chests[i], draft.chest));

        // Fila 3: Pantalones
        String[] legs = {"legs", "legs_assault", "legs_ammo", "legs_stealth"};
        for (int i = 0; i < legs.length; i++) inv.setItem(27 + i, markSelected(legs[i], draft.legs));

        // Fila 4: Botas
        String[] boots = {"boots", "boots_speed", "boots_jump", "boots_ghost"};
        for (int i = 0; i < boots.length; i++) inv.setItem(36 + i, markSelected(boots[i], draft.boots));

        inv.setItem(49, make(Material.EMERALD_BLOCK, 1, "confirm_custom", ChatColor.GREEN + "" + ChatColor.BOLD + "CONFIRMAR Y EQUIPAR"));
        inv.setItem(45, make(Material.ARROW, 1, "back_loadout", ChatColor.YELLOW + "Volver a Presets"));
        p.openInventory(inv);
    }

    private ItemStack markSelected(String id, String selected) {
        ItemStack is = createGunGuardItem(id, 1);
        if (id.equals(selected)) {
            ItemMeta m = is.getItemMeta();
            m.setDisplayName(ChatColor.GREEN + "[✓] " + m.getDisplayName());
            is.setItemMeta(m);
        }
        return is;
    }

    @EventHandler
    public void onMenuClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player p)) return;
        String title = event.getView().getTitle();
        if (!title.equals(LOADOUT_MENU_TITLE) && !title.equals(CUSTOM_MENU_TITLE)) return;
        event.setCancelled(true);

        String id = getItemId(event.getCurrentItem());
        if (id == null) return;

        if (title.equals(LOADOUT_MENU_TITLE)) {
            if (id.equals("open_custom")) { openCustomMenu(p); return; }
            applyPreset(p, id);
            p.closeInventory();
            return;
        }

        CustomLoadout draft = customDraft.computeIfAbsent(p.getUniqueId(), k -> new CustomLoadout());
        if (id.equals("back_loadout")) { openLoadoutMenu(p); return; }
        if (id.equals("toggle_shield")) { draft.shield = !draft.shield; openCustomMenu(p); return; }
        if (id.equals("confirm_custom")) {
            if (draft.weapons.isEmpty()) draft.weapons.add("pistol");
            equipLoadout(p, draft, List.of("grenade_frag", "grenade_recon"));
            p.closeInventory();
            return;
        }

        if (id.equals("pistol") || id.equals("smg") || id.equals("shotgun") || id.equals("sniper") || id.equals("rocket_launcher")) {
            if (draft.weapons.contains(id)) draft.weapons.remove(id);
            else {
                if (draft.weapons.size() >= 2) draft.weapons.remove(0);
                draft.weapons.add(id);
            }
        } else if (id.startsWith("helmet")) draft.helmet = id;
        else if (id.startsWith("chest")) draft.chest = id;
        else if (id.startsWith("legs")) draft.legs = id;
        else if (id.startsWith("boots")) draft.boots = id;
        openCustomMenu(p);
    }

    private void applyPreset(Player p, String preset) {
        CustomLoadout cl = new CustomLoadout();
        List<String> nades = switch (preset) {
            case "preset_sniper" -> {
                cl.weapons = List.of("sniper", "pistol");
                cl.helmet = "helmet_crit"; cl.chest = "chest_quick"; cl.legs = "legs_stealth"; cl.boots = "boots_speed";
                yield List.of("grenade_recon", "grenade_poison");
            }
            case "preset_shotgun" -> {
                cl.weapons = List.of("shotgun", "smg"); cl.shield = true;
                cl.helmet = "helmet_visor"; cl.chest = "chest_dmg"; cl.legs = "legs"; cl.boots = "boots_jump";
                yield List.of("grenade_poison", "grenade_slow");
            }
            case "preset_grenadier" -> {
                cl.weapons = List.of("rocket_launcher", "smg");
                cl.helmet = "helmet_vision"; cl.chest = "chest_blast"; cl.legs = "legs_ammo"; cl.boots = "boots_ghost";
                yield List.of("grenade_frag", "grenade_frag", "grenade_frag", "grenade_recon");
            }
            case "preset_tank" -> {
                cl.weapons = List.of("shotgun", "pistol"); cl.shield = true;
                cl.helmet = "helmet"; cl.chest = "chest"; cl.legs = "legs"; cl.boots = "boots";
                yield List.of("grenade_slow", "grenade_heal");
            }
            default -> {
                cl.weapons = List.of("smg", "pistol");
                cl.helmet = "helmet_medic"; cl.chest = "chest_regen"; cl.legs = "legs"; cl.boots = "boots_speed";
                yield List.of("grenade_heal", "grenade_heal", "grenade_recon");
            }
        };
        equipLoadout(p, cl, nades);
    }

    private void equipLoadout(Player p, CustomLoadout cl, List<String> grenades) {
        p.getInventory().clear();
        for (String w : cl.weapons) {
            p.getInventory().addItem(createGunGuardItem(w, 1));
            if (w.equals("rocket_launcher")) p.getInventory().addItem(createGunGuardItem("rocket_ammo", 8));
            else if (w.equals("sniper")) {
                p.getInventory().addItem(createGunGuardItem("bullet_std", 24));
                p.getInventory().addItem(createGunGuardItem("bullet_insta", 6));
            } else {
                p.getInventory().addItem(createGunGuardItem("bullet_std", 48));
                if (!w.equals("shotgun")) p.getInventory().addItem(createGunGuardItem("bullet_stun", 16));
            }
        }
        for (String g : grenades) p.getInventory().addItem(createGunGuardItem(g, 1));

        p.getInventory().setHelmet(createGunGuardItem(cl.helmet, 1));
        p.getInventory().setChestplate(createGunGuardItem(cl.chest, 1));
        p.getInventory().setLeggings(createGunGuardItem(cl.legs, 1));
        p.getInventory().setBoots(createGunGuardItem(cl.boots, 1));
        p.getInventory().setItemInOffHand(cl.shield ? createGunGuardItem("shield", 1) : null);

        applyArmorAttributes(p);
        p.playSound(p.getLocation(), Sound.ITEM_ARMOR_EQUIP_IRON, 1.0f, 1.1f);
        p.sendMessage(ChatColor.GREEN + "[GunGuard] ¡Clase equipada!");
    }

    // =========================================================================
    // 6. BUCLE PASIVO (ZOOM SNIPER, ARMADURAS, VELOCIDAD, REGEN)
    // =========================================================================

    private void startPassiveLoop() {
        new BukkitRunnable() {
            @Override
            public void run() {
                long now = System.currentTimeMillis();
                for (Player p : Bukkit.getOnlinePlayers()) {
                    applyArmorAttributes(p);

                    // Zoom de Francotirador al mantener Shift
                    String handId = getItemId(p.getInventory().getItemInMainHand());
                    if ("sniper".equals(handId) && p.isSneaking()) {
                        p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 10, 4, false, false, false));
                        p.spigot().sendMessage(ChatMessageType.ACTION_BAR, new TextComponent(ChatColor.AQUA + "[MIRA ACTIVA]"));
                    }

                    // Visión Nocturna + alerta Casco Táctico
                    if (hasArmor(p, "helmet_vision")) {
                        p.addPotionEffect(new PotionEffect(PotionEffectType.NIGHT_VISION, 240, 0, false, false, false));
                    }

                    // Botas Velocidad / Salto
                    if (hasArmor(p, "boots_speed")) {
                        p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 40, 0, false, false, false));
                    }
                    if (hasArmor(p, "boots_jump")) {
                        p.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, 40, 1, false, false, false));
                    }

                    // Chaleco Regeneración tras 5s sin daño
                    if (hasArmor(p, "chest_regen") && now - lastDamageTime.getOrDefault(p.getUniqueId(), 0L) >= 5000L) {
                        p.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 40, 0, false, false, false));
                    }
                }
            }
        }.runTaskTimer(this, 10L, 10L);
    }

    private void applyArmorAttributes(Player p) {
        double maxHp = 20.0;
        if (hasArmor(p, "helmet_crit")) maxHp -= 4.0;
        if (hasArmor(p, "chest_regen")) maxHp -= 2.0;
        if (hasArmor(p, "boots_speed")) maxHp -= 2.0;
        maxHp = Math.max(8.0, maxHp);

        AttributeInstance hpAttr = p.getAttribute(Attribute.MAX_HEALTH);
        if (hpAttr != null && hpAttr.getBaseValue() != maxHp) {
            hpAttr.setBaseValue(maxHp);
            if (p.getHealth() > maxHp) p.setHealth(maxHp);
        }

        double speed = 0.1;
        speed -= countArmor(p, "helmet", "chest", "legs", "boots") * 0.005;
        if (hasArmor(p, "helmet_visor")) speed -= 0.01;
        if (hasArmor(p, "chest_regen")) speed -= 0.01;
        if (hasArmor(p, "legs_ammo")) speed -= 0.01;
        speed = Math.max(0.06, speed);

        AttributeInstance spdAttr = p.getAttribute(Attribute.MOVEMENT_SPEED);
        if (spdAttr != null && Math.abs(spdAttr.getBaseValue() - speed) > 0.001) {
            spdAttr.setBaseValue(speed);
        }
    }

    private void resetPlayerAttributes(Player p) {
        AttributeInstance hp = p.getAttribute(Attribute.MAX_HEALTH);
        if (hp != null) hp.setBaseValue(20.0);
        AttributeInstance spd = p.getAttribute(Attribute.MOVEMENT_SPEED);
        if (spd != null) spd.setBaseValue(0.1);
    }

    private double getAttackerDamageMultiplier(Player shooter, String gunId) {
        double m = 1.0;
        if (hasArmor(shooter, "helmet_crit") && (gunId.equals("sniper") || gunId.equals("pistol"))) m *= 1.20;
        if (hasArmor(shooter, "chest_dmg") && (gunId.equals("shotgun") || gunId.equals("rocket_launcher"))) m *= 1.25;
        if (hasArmor(shooter, "helmet_medic")) m *= 0.85;
        if (hasArmor(shooter, "boots_ghost")) m *= 0.90;
        if (hasArmor(shooter, "legs_stealth") && (gunId.equals("shotgun") || gunId.equals("rocket_launcher"))) m *= 0.80;
        if (System.currentTimeMillis() < assaultBuffEnd.getOrDefault(shooter.getUniqueId(), 0L)) m *= 1.15;
        return m;
    }

    private double getDefenderBulletMultiplier(Player victim, String gunId) {
        double antibalas = countArmor(victim, "helmet", "chest", "legs", "boots") * 0.10;
        double m = 1.0 - antibalas;
        if (hasArmor(victim, "chest_quick")) m *= 1.15;
        if (hasArmor(victim, "chest_blast") && (gunId.equals("smg") || gunId.equals("pistol"))) m *= 1.20;
        if (hasArmor(victim, "boots_jump") && gunId.equals("shotgun")) m *= 1.15;
        return m;
    }

    private double getCooldownMultiplier(Player p) {
        double m = 1.0;
        if (hasArmor(p, "chest_quick")) m *= 0.75;
        if (hasArmor(p, "chest_dmg")) m *= 1.20;
        return m;
    }

    // =========================================================================
    // 7. PUNTOS DE CAPTURA (30s, EN DISPUTA, BOSSBAR, PARTIDA 10 MIN)
    // =========================================================================

    private void startCaptureLoop() {
        new BukkitRunnable() {
            @Override
            public void run() {
                if (gameWon) return;
                for (CapturePoint cp : capturePoints) {
                    Set<String> teamsInside = new HashSet<>();
                    for (Player p : cp.loc.getWorld().getPlayers()) {
                        if (p.getLocation().distanceSquared(cp.loc) <= 9.0) {
                            teamsInside.add(playerTeam.getOrDefault(p.getUniqueId(), "ROJO"));
                            cp.bar.addPlayer(p);
                        } else {
                            cp.bar.removePlayer(p);
                        }
                    }

                    if (teamsInside.size() >= 2) {
                        cp.bar.setTitle(ChatColor.RED + "Punto " + cp.name + " - ¡EN DISPUTA!");
                        cp.bar.setColor(BarColor.RED);
                        continue;
                    }

                    if (teamsInside.size() == 1) {
                        String t = teamsInside.iterator().next();
                        if (!t.equals(cp.owner)) {
                            if (!t.equals(cp.capturingTeam)) {
                                cp.capturingTeam = t;
                                cp.progress = 0;
                                Bukkit.broadcastMessage(ChatColor.YELLOW + "[GunGuard] ¡El equipo " + t + " está capturando el Punto " + cp.name + "!");
                            }
                            cp.progress++;
                            cp.bar.setProgress(Math.min(1.0, (double) cp.progress / CAPTURE_SECONDS));
                            cp.bar.setTitle(ChatColor.GOLD + "Punto " + cp.name + " - " + t + " (" + cp.progress + "/" + CAPTURE_SECONDS + "s)");
                            if (cp.progress >= CAPTURE_SECONDS) {
                                cp.owner = t;
                                cp.capturingTeam = null;
                                cp.bar.setColor(BarColor.GREEN);
                                Bukkit.broadcastMessage(ChatColor.GREEN + "[GunGuard] ¡El equipo " + t + " capturó el Punto " + cp.name + "!");
                            }
                        }
                    }

                    if (matchRunning && !cp.owner.equals("NEUTRAL")) {
                        teamScores.put(cp.owner, teamScores.getOrDefault(cp.owner, 0) + 1);
                    }
                }

                if (matchRunning) {
                    matchTimeLeft--;
                    int min = matchTimeLeft / 60;
                    int sec = matchTimeLeft % 60;
                    String timeStr = String.format("%02d:%02d", min, sec);

                    if (matchBar != null) {
                        StringBuilder sb = new StringBuilder();
                        teamScores.forEach((team, sc) -> {
                            if (sc > 0) sb.append(team).append(": ").append(sc).append("  ");
                        });
                        String scores = sb.length() > 0 ? sb.toString().trim() : "Sin puntos";
                        matchBar.setTitle(ChatColor.GOLD + "Tiempo: " + ChatColor.WHITE + timeStr + ChatColor.GRAY + " | " + scores);
                        matchBar.setProgress(Math.max(0.0, (double) matchTimeLeft / MATCH_SECONDS));
                        for (Player p : Bukkit.getOnlinePlayers()) {
                            if (!matchBar.getPlayers().contains(p)) matchBar.addPlayer(p);
                        }
                    }

                    if (matchTimeLeft <= 0) {
                        endMatchByTime();
                    }
                }
            }
        }.runTaskTimer(this, 20L, 20L);
    }

    // =========================================================================
    // 8. UTILIDADES DE ARENA, DURABILIDAD Y ARMADURA
    // =========================================================================

    private void saveArena(Player p, String name) {
        Location l1 = pos1Map.get(p.getUniqueId());
        Location l2 = pos2Map.get(p.getUniqueId());
        if (l1 == null || l2 == null) { p.sendMessage(ChatColor.RED + "Fija pos1 y pos2 primero."); return; }
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(arenasFile);
        String base = "arenas." + name + ".";
        cfg.set(base + "world", l1.getWorld().getName());
        cfg.set(base + "minX", Math.min(l1.getBlockX(), l2.getBlockX()));
        cfg.set(base + "minY", Math.min(l1.getBlockY(), l2.getBlockY()));
        cfg.set(base + "minZ", Math.min(l1.getBlockZ(), l2.getBlockZ()));
        cfg.set(base + "maxX", Math.max(l1.getBlockX(), l2.getBlockX()));
        cfg.set(base + "maxY", Math.max(l1.getBlockY(), l2.getBlockY()));
        cfg.set(base + "maxZ", Math.max(l1.getBlockZ(), l2.getBlockZ()));
        List<String> blocks = new ArrayList<>();
        for (int x = Math.min(l1.getBlockX(), l2.getBlockX()); x <= Math.max(l1.getBlockX(), l2.getBlockX()); x++) {
            for (int y = Math.min(l1.getBlockY(), l2.getBlockY()); y <= Math.max(l1.getBlockY(), l2.getBlockY()); y++) {
                for (int z = Math.min(l1.getBlockZ(), l2.getBlockZ()); z <= Math.max(l1.getBlockZ(), l2.getBlockZ()); z++) {
                    blocks.add(x + "," + y + "," + z + "," + l1.getWorld().getBlockAt(x, y, z).getType().name());
                }
            }
        }
        cfg.set(base + "blocks", blocks);
        try { cfg.save(arenasFile); p.sendMessage(ChatColor.GREEN + "[GunGuard] Arena '" + name + "' guardada."); }
        catch (IOException e) { p.sendMessage(ChatColor.RED + "Error guardando arena."); }
    }

    private void resetArena(CommandSender sender, String name) {
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(arenasFile);
        String base = "arenas." + name + ".";
        String wn = cfg.getString(base + "world");
        World w = wn != null ? Bukkit.getWorld(wn) : null;
        if (w == null) { sender.sendMessage(ChatColor.RED + "Arena no encontrada."); return; }
        for (String line : cfg.getStringList(base + "blocks")) {
            String[] sp = line.split(",");
            w.getBlockAt(Integer.parseInt(sp[0]), Integer.parseInt(sp[1]), Integer.parseInt(sp[2])).setType(Material.valueOf(sp[3]), false);
        }
        for (CapturePoint cp : capturePoints) {
            cp.owner = "NEUTRAL"; cp.progress = 0; cp.capturingTeam = null;
            cp.bar.setProgress(0.0); cp.bar.setTitle(ChatColor.YELLOW + "Punto " + cp.name + " - Neutral");
            cp.bar.setColor(BarColor.WHITE);
        }
        for (String t : teamScores.keySet()) teamScores.put(t, 0);
        gameWon = false;
        matchRunning = false;
        matchTimeLeft = MATCH_SECONDS;
        if (matchBar != null) matchBar.removeAll();
        sender.sendMessage(ChatColor.GREEN + "[GunGuard] Arena '" + name + "' restaurada y puntos reiniciados.");
    }

    private void damageShield(Player p, int amt) {
        ItemStack off = p.getInventory().getItemInOffHand();
        if (off.getType() != Material.SHIELD || !(off.getItemMeta() instanceof Damageable dm)) return;
        int next = dm.getDamage() + amt;
        if (next >= off.getType().getMaxDurability()) {
            p.getInventory().setItemInOffHand(null);
            p.playSound(p.getLocation(), Sound.ITEM_SHIELD_BREAK, 1.0f, 1.0f);
        } else {
            dm.setDamage(next);
            off.setItemMeta(dm);
            if (next > off.getType().getMaxDurability() * 0.8) {
                p.spigot().sendMessage(ChatMessageType.ACTION_BAR, new TextComponent(ChatColor.RED + "¡Tu escudo está a punto de romperse!"));
            }
        }
    }

    private void damageArmorPieces(Player p, int amt) {
        ItemStack[] armor = p.getInventory().getArmorContents();
        for (int i = 0; i < armor.length; i++) {
            ItemStack piece = armor[i];
            if (piece == null || !(piece.getItemMeta() instanceof Damageable dm)) continue;
            int next = dm.getDamage() + amt;
            if (next >= piece.getType().getMaxDurability()) armor[i] = null;
            else { dm.setDamage(next); piece.setItemMeta(dm); }
        }
        p.getInventory().setArmorContents(armor);
    }

    private boolean consumeAmmo(Player p, String ammoId) {
        ItemStack[] c = p.getInventory().getContents();
        for (int i = 0; i < c.length; i++) {
            if (ammoId.equals(getItemId(c[i]))) {
                if (c[i].getAmount() > 1) c[i].setAmount(c[i].getAmount() - 1);
                else p.getInventory().setItem(i, null);
                return true;
            }
        }
        return false;
    }

    private boolean hasShield(Player p) {
        return "shield".equals(getItemId(p.getInventory().getItemInOffHand()));
    }

    private boolean hasArmor(Player p, String targetId) {
        for (ItemStack it : p.getInventory().getArmorContents()) {
            if (targetId.equals(getItemId(it))) return true;
        }
        return false;
    }

    private int countArmor(Player p, String... ids) {
        int c = 0;
        Set<String> set = Set.of(ids);
        for (ItemStack it : p.getInventory().getArmorContents()) {
            String id = getItemId(it);
            if (id != null && set.contains(id)) c++;
        }
        return c;
    }

    private boolean isSameTeam(Player a, Player b) {
        return playerTeam.getOrDefault(a.getUniqueId(), "A").equals(playerTeam.getOrDefault(b.getUniqueId(), "B"));
    }

    private int parseInt(String s, int def) {
        try { return Integer.parseInt(s); } catch (Exception e) { return def; }
    }
}
