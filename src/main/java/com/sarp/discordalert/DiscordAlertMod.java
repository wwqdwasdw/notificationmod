package com.sarp.discordalert;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.OutputStream;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class DiscordAlertMod implements ClientModInitializer {
    public static final String MOD_ID = "discordalert";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    
    private static final String BOT_URL = "https://discord-alert-bot-n226.onrender.com";
    private static final String WEBHOOK_URL = "https://discord.com/api/webhooks/1461386934260732110/gxm36fmx5AHNKGLOPm4jlqFU03qN-fXM0ygysXDNt7YRI2HAnuthKf-faW3SA8OydhrO";
    private static final double ALERT_DISTANCE = 20.0;
    private static final int CHECK_INTERVAL = 20;
    private static final int BEACON_CHECK_INTERVAL = 40;
    private static final int WAYPOINT_DISPLAY_INTERVAL = 100; // Show waypoint info every 5 seconds
    private static final int STRICT_CHECK_INTERVAL = 20; // Check for non-team players every second
    private static final String COMMAND_PREFIX = "!";
    
    private static final Set<String> ENEMY_PLAYERS = new HashSet<>();
    private static final Set<String> TEAM_PLAYERS = new HashSet<>();
    private static final Set<String> SAFE_ZONES = new HashSet<>();
    
    static {
        ENEMY_PLAYERS.add("limesuit");
        ENEMY_PLAYERS.add("carpfish1ng63");
    }
    
    private int tickCounter = 0;
    private int beaconTickCounter = 0;
    private int waypointDisplayCounter = 0;
    private int strictCheckCounter = 0;
    private Map<String, Long> lastAlertTime = new HashMap<>();
    private Map<String, Long> lastEnemyAlert = new HashMap<>();
    private Map<String, Long> lastStrictAlert = new HashMap<>();
    private Map<String, BeaconWaypoint> activeWaypoints = new HashMap<>();
    private static final long ALERT_COOLDOWN = 30000;
    private static final long ENEMY_ALERT_COOLDOWN = 60000;
    private static final long STRICT_ALERT_COOLDOWN = 10000; // 10 seconds between strict alerts
    
    private boolean enabled = true;
    private boolean stealthMode = false;
    private boolean strictMode = false;
    private float healthThreshold = 8.0f; // 4 hearts

    @Override
    public void onInitializeClient() {
        LOGGER.info("Discord Alert Mod initialized!");
        
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            tickCounter++;
            beaconTickCounter++;
            waypointDisplayCounter++;
            strictCheckCounter++;
            
            if (tickCounter >= CHECK_INTERVAL) {
                tickCounter = 0;
                checkPlayer(client);
                checkEnemyPlayers(client);
            }
            
            if (beaconTickCounter >= BEACON_CHECK_INTERVAL) {
                beaconTickCounter = 0;
                checkBeacons(client);
            }
            
            if (waypointDisplayCounter >= WAYPOINT_DISPLAY_INTERVAL) {
                waypointDisplayCounter = 0;
                displayWaypointInfo(client);
            }
            
            if (strictCheckCounter >= STRICT_CHECK_INTERVAL) {
                strictCheckCounter = 0;
                checkStrictMode(client);
            }
            
            updateWaypoints(client);
        });
        
        ClientSendMessageEvents.ALLOW_CHAT.register(message -> {
            if (message.startsWith(COMMAND_PREFIX)) {
                handleCommand(message.substring(COMMAND_PREFIX.length()));
                return false;
            }
            return true;
        });
    }

    private void handleCommand(String message) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        
        String[] parts = message.split(" ", 3);
        String cmd = parts[0].toLowerCase();
        
        switch (cmd) {
            case "alert":
                if (parts.length > 1) {
                    String arg = parts[1].toLowerCase();
                    if (arg.equals("on") || arg.equals("enable")) {
                        enabled = true;
                        sendFeedback("§aAlerts enabled");
                    } else if (arg.equals("off") || arg.equals("disable")) {
                        enabled = false;
                        sendFeedback("§cAlerts disabled");
                    } else {
                        sendFeedback("§cUsage: " + COMMAND_PREFIX + "alert <on|off>");
                    }
                } else {
                    sendFeedback("§eAlerts: " + (enabled ? "§aENABLED" : "§cDISABLED"));
                }
                break;
                
            case "help":
                sendHelpBeacon(mc.player);
                sendFeedback("§a§l[!] HELP SIGNAL SENT TO TEAMMATES!");
                break;
                
            case "health":
                if (parts.length > 1) {
                    try {
                        float hearts = Float.parseFloat(parts[1]);
                        if (hearts > 0 && hearts <= 20) {
                            healthThreshold = hearts * 2; // Convert hearts to HP
                            sendFeedback("§aHealth threshold set to §f" + hearts + " hearts §7(" + healthThreshold + " HP)");
                        } else {
                            sendFeedback("§cHealth must be between 0.5 and 20 hearts");
                        }
                    } catch (NumberFormatException e) {
                        sendFeedback("§cUsage: " + COMMAND_PREFIX + "health <hearts>");
                    }
                } else {
                    sendFeedback("§eCurrent health threshold: §f" + (healthThreshold / 2) + " hearts §7(" + healthThreshold + " HP)");
                }
                break;
                
            case "stealth":
                stealthMode = !stealthMode;
                sendFeedback(stealthMode ? "§e§lStealth Mode: §aON §7(Discord webhooks disabled)" : "§e§lStealth Mode: §cOFF");
                break;
                
            case "strictnotif":
                strictMode = !strictMode;
                sendFeedback(strictMode ? "§c§lStrict Mode: §aON §7(Non-team alerts enabled)" : "§c§lStrict Mode: §cOFF");
                break;
                
            case "enemy":
                handleEnemyCommand(parts);
                break;
                
            case "team":
                handleTeamCommand(parts);
                break;
                
            case "signals":
                listActiveSignals();
                break;
                
            case "loc":
                shareLocation(mc.player);
                break;
                
            case "safe":
                handleSafeZoneCommand(parts, mc.player);
                break;
                
            case "alertdistance":
            case "distance":
                sendFeedback("§eAlert distance: §f" + ALERT_DISTANCE + " blocks");
                break;
                
            case "commands":
            case "?":
                sendFeedback("§6§l=== Discord Alert Commands ===");
                sendFeedback("§e" + COMMAND_PREFIX + "help §7- Send help signal");
                sendFeedback("§e" + COMMAND_PREFIX + "health <hearts> §7- Set help threshold");
                sendFeedback("§e" + COMMAND_PREFIX + "stealth §7- Toggle stealth mode");
                sendFeedback("§e" + COMMAND_PREFIX + "strictnotif §7- Toggle strict mode");
                sendFeedback("§e" + COMMAND_PREFIX + "enemy <add|remove|list> §7- Manage enemies");
                sendFeedback("§e" + COMMAND_PREFIX + "team <add|remove|list> §7- Manage team");
                sendFeedback("§e" + COMMAND_PREFIX + "signals §7- List active help signals");
                sendFeedback("§e" + COMMAND_PREFIX + "loc §7- Share your location");
                sendFeedback("§e" + COMMAND_PREFIX + "safe <add|remove|list> §7- Manage safe zones");
                break;
                
            default:
                sendFeedback("§cUnknown command. Type §e" + COMMAND_PREFIX + "commands §cfor help.");
                break;
        }
    }
    
    private void handleEnemyCommand(String[] parts) {
        if (parts.length < 2) {
            sendFeedback("§cUsage: " + COMMAND_PREFIX + "enemy <add|remove|list> [name]");
            return;
        }
        
        String action = parts[1].toLowerCase();
        
        switch (action) {
            case "add":
                if (parts.length < 3) {
                    sendFeedback("§cUsage: " + COMMAND_PREFIX + "enemy add <playername>");
                    return;
                }
                String addName = parts[2].toLowerCase();
                ENEMY_PLAYERS.add(addName);
                sendFeedback("§aAdded §f" + parts[2] + " §ato enemy list");
                break;
                
            case "remove":
                if (parts.length < 3) {
                    sendFeedback("§cUsage: " + COMMAND_PREFIX + "enemy remove <playername>");
                    return;
                }
                String removeName = parts[2].toLowerCase();
                if (ENEMY_PLAYERS.remove(removeName)) {
                    sendFeedback("§aRemoved §f" + parts[2] + " §afrom enemy list");
                } else {
                    sendFeedback("§c" + parts[2] + " is not in enemy list");
                }
                break;
                
            case "list":
                if (ENEMY_PLAYERS.isEmpty()) {
                    sendFeedback("§eEnemy list is empty");
                } else {
                    sendFeedback("§6§lEnemy List:");
                    for (String enemy : ENEMY_PLAYERS) {
                        sendFeedback("§c- " + enemy);
                    }
                }
                break;
                
            default:
                sendFeedback("§cUsage: " + COMMAND_PREFIX + "enemy <add|remove|list>");
                break;
        }
    }
    
    private void handleTeamCommand(String[] parts) {
        if (parts.length < 2) {
            sendFeedback("§cUsage: " + COMMAND_PREFIX + "team <add|remove|list> [name]");
            return;
        }
        
        String action = parts[1].toLowerCase();
        
        switch (action) {
            case "add":
                if (parts.length < 3) {
                    sendFeedback("§cUsage: " + COMMAND_PREFIX + "team add <playername>");
                    return;
                }
                String addName = parts[2].toLowerCase();
                TEAM_PLAYERS.add(addName);
                sendFeedback("§aAdded §f" + parts[2] + " §ato team list");
                break;
                
            case "remove":
                if (parts.length < 3) {
                    sendFeedback("§cUsage: " + COMMAND_PREFIX + "team remove <playername>");
                    return;
                }
                String removeName = parts[2].toLowerCase();
                if (TEAM_PLAYERS.remove(removeName)) {
                    sendFeedback("§aRemoved §f" + parts[2] + " §afrom team list");
                } else {
                    sendFeedback("§c" + parts[2] + " is not in team list");
                }
                break;
                
            case "list":
                if (TEAM_PLAYERS.isEmpty()) {
                    sendFeedback("§eTeam list is empty");
                } else {
                    sendFeedback("§a§lTeam List:");
                    for (String teammate : TEAM_PLAYERS) {
                        sendFeedback("§a- " + teammate);
                    }
                }
                break;
                
            default:
                sendFeedback("§cUsage: " + COMMAND_PREFIX + "team <add|remove|list>");
                break;
        }
    }
    
    private void handleSafeZoneCommand(String[] parts, Player player) {
        if (parts.length < 2) {
            sendFeedback("§cUsage: " + COMMAND_PREFIX + "safe <add|remove|list> [name]");
            return;
        }
        
        String action = parts[1].toLowerCase();
        
        switch (action) {
            case "add":
                if (parts.length < 3) {
                    sendFeedback("§cUsage: " + COMMAND_PREFIX + "safe add <name>");
                    return;
                }
                String zoneName = parts[2];
                String coords = String.format("%d,%d,%d", 
                    (int)player.getX(), (int)player.getY(), (int)player.getZ());
                SAFE_ZONES.add(zoneName + ":" + coords);
                sendFeedback("§aSafe zone §f" + zoneName + " §aadded at current location");
                break;
                
            case "remove":
                if (parts.length < 3) {
                    sendFeedback("§cUsage: " + COMMAND_PREFIX + "safe remove <name>");
                    return;
                }
                String removeZone = parts[2];
                boolean removed = SAFE_ZONES.removeIf(zone -> zone.startsWith(removeZone + ":"));
                if (removed) {
                    sendFeedback("§aRemoved safe zone §f" + removeZone);
                } else {
                    sendFeedback("§cSafe zone " + removeZone + " not found");
                }
                break;
                
            case "list":
                if (SAFE_ZONES.isEmpty()) {
                    sendFeedback("§eNo safe zones set");
                } else {
                    sendFeedback("§6§lSafe Zones:");
                    for (String zone : SAFE_ZONES) {
                        String[] zoneData = zone.split(":");
                        sendFeedback("§e- " + zoneData[0] + " §7(" + zoneData[1] + ")");
                    }
                }
                break;
                
            default:
                sendFeedback("§cUsage: " + COMMAND_PREFIX + "safe <add|remove|list>");
                break;
        }
    }
    
    private void shareLocation(Player player) {
        String playerName = player.getGameProfile().name();
        double x = player.getX();
        double y = player.getY();
        double z = player.getZ();
        
        sendFeedback("§aSharing location with team...");
        
        if (!stealthMode) {
            String message = String.format("📍 **%s** shared location: **%.1f, %.1f, %.1f**", 
                playerName, x, y, z);
            sendWebhook(message);
        }
    }
    
    private void listActiveSignals() {
        if (activeWaypoints.isEmpty()) {
            sendFeedback("§eNo active help signals");
            return;
        }
        
        sendFeedback("§c§l=== Active Help Signals ===");
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        
        for (BeaconWaypoint waypoint : activeWaypoints.values()) {
            double distance = 0;
            if (player != null) {
                distance = Math.sqrt(
                    Math.pow(player.getX() - waypoint.x, 2) +
                    Math.pow(player.getY() - waypoint.y, 2) +
                    Math.pow(player.getZ() - waypoint.z, 2)
                );
            }
            sendFeedback(String.format("§c%s §7- §f%.0fm away §7- (%.0f, %.0f, %.0f)", 
                waypoint.playerName, distance, waypoint.x, waypoint.y, waypoint.z));
        }
    }
    
    private void displayWaypointInfo(Minecraft mc) {
        LocalPlayer player = mc.player;
        if (player == null || activeWaypoints.isEmpty()) return;
        
        for (BeaconWaypoint waypoint : activeWaypoints.values()) {
            double dx = waypoint.x - player.getX();
            double dy = waypoint.y - player.getY();
            double dz = waypoint.z - player.getZ();
            double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
            
            double angle = Math.toDegrees(Math.atan2(dz, dx)) - 90;
            double playerYaw = player.getYRot();
            double relativeAngle = ((angle - playerYaw) % 360 + 360) % 360;
            
            String direction;
            if (relativeAngle < 22.5 || relativeAngle >= 337.5) {
                direction = "NORTH ↑";
            } else if (relativeAngle < 67.5) {
                direction = "NORTH-EAST ↗";
            } else if (relativeAngle < 112.5) {
                direction = "EAST →";
            } else if (relativeAngle < 157.5) {
                direction = "SOUTH-EAST ↘";
            } else if (relativeAngle < 202.5) {
                direction = "SOUTH ↓";
            } else if (relativeAngle < 247.5) {
                direction = "SOUTH-WEST ↙";
            } else if (relativeAngle < 292.5) {
                direction = "WEST ←";
            } else {
                direction = "NORTH-WEST ↖";
            }
            
            sendFeedback(String.format("§c§l[!] §e%s §7- §f%.0fm §7- %s", 
                waypoint.playerName, distance, direction));
        }
    }
    
    private void checkStrictMode(Minecraft mc) {
        if (!strictMode || !enabled) return;
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        if (player == null || level == null) return;
        
        long currentTime = System.currentTimeMillis();
        String myName = player.getGameProfile().name().toLowerCase();
        
        for (Player p : level.players()) {
            if (p.equals(player)) continue;
            
            String name = p.getGameProfile().name();
            String nameLower = name.toLowerCase();
            
            // Skip if in team list
            if (TEAM_PLAYERS.contains(nameLower)) continue;
            
            // Check if we should alert
            Long lastAlert = lastStrictAlert.get(nameLower);
            if (lastAlert != null && (currentTime - lastAlert) < STRICT_ALERT_COOLDOWN) continue;
            
            // Trigger alert
            lastStrictAlert.put(nameLower, currentTime);
            
            // Play sound 3 times
            for (int i = 0; i < 3; i++) {
                final int delay = i;
                new Thread(() -> {
                    try {
                        Thread.sleep(delay * 300); // 300ms between sounds
                        mc.execute(() -> {
                            level.playLocalSound(player.getX(), player.getY(), player.getZ(), 
                                SoundEvents.WITHER_SHOOT, SoundSource.PLAYERS, 1.0f, 1.0f, false);
                        });
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }).start();
            }
            
            // Show in chat
            sendFeedback("§c§l[STRICT] §f" + name + " §cis not in your team! §7(within render distance)");
            
            // Notify teammates
            if (!stealthMode) {
                Minecraft minecraft = Minecraft.getInstance();
                String serverName = "Unknown";
                if (minecraft.getCurrentServer() != null) {
                    serverName = minecraft.getCurrentServer().ip;
                }
                
                String message = String.format("⚠️ **STRICT ALERT:** %s detected **%s** on server **%s**", 
                    myName, name, serverName);
                sendWebhook(message);
            }
        }
    }
    
    private void sendFeedback(String message) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.player.displayClientMessage(Component.literal(message), false);
        }
    }

    private void checkPlayer(Minecraft mc) {
        if (!enabled) return;
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        if (player == null || level == null) return;
        
        if (player.getHealth() <= healthThreshold) {
            List<Player> nearbyPlayers = level.players().stream()
                .filter(p -> !p.equals(player))
                .filter(p -> p.distanceToSqr(player) <= ALERT_DISTANCE * ALERT_DISTANCE)
                .map(p -> (Player) p)
                .toList();
                
            if (nearbyPlayers.size() >= 2) {
                String playerName = player.getGameProfile().name();
                long currentTime = System.currentTimeMillis();
                Long lastAlert = lastAlertTime.get(playerName);
                
                if (lastAlert == null || (currentTime - lastAlert) > ALERT_COOLDOWN) {
                    if (!stealthMode) {
                        sendDangerAlert(player, nearbyPlayers);
                    }
                    sendHelpBeacon(player);
                    lastAlertTime.put(playerName, currentTime);
                }
            }
        }
    }

    private void checkEnemyPlayers(Minecraft mc) {
        if (!enabled) return;
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        if (player == null || level == null) return;
        
        long currentTime = System.currentTimeMillis();
        
        for (Player p : level.players()) {
            if (p.equals(player)) continue;
            
            String name = p.getGameProfile().name().toLowerCase();
            if (ENEMY_PLAYERS.contains(name)) {
                Long lastAlert = lastEnemyAlert.get(name);
                
                if (lastAlert == null || (currentTime - lastAlert) > ENEMY_ALERT_COOLDOWN) {
                    sendFeedback("§c§l[WARNING] §e" + p.getGameProfile().name() + " §cis in your render distance!");
                    if (!stealthMode) {
                        sendEnemySurveillance(p);
                    }
                    lastEnemyAlert.put(name, currentTime);
                }
            }
        }
    }

    private void sendHelpBeacon(Player player) {
        new Thread(() -> {
            try {
                String playerName = player.getGameProfile().name();
                double x = player.getX();
                double y = player.getY();
                double z = player.getZ();
                
                Minecraft mc = Minecraft.getInstance();
                String serverName = "Unknown";
                if (mc.getCurrentServer() != null) {
                    serverName = mc.getCurrentServer().ip;
                }
                
                serverName = serverName.replace("\\", "\\\\").replace("\"", "\\\"");
                
                ClientLevel level = mc.level;
                List<String> enemies = new ArrayList<>();
                if (level != null) {
                    for (Player p : level.players()) {
                        if (p.equals(player)) continue;
                        double distance = Math.sqrt(player.distanceToSqr(p));
                        if (distance <= ALERT_DISTANCE) {
                            String enemyName = p.getGameProfile().name()
                                .replace("\\", "\\\\")
                                .replace("\"", "\\\"");
                            enemies.add(enemyName);
                        }
                    }
                }
                
                URL url = new URL(BOT_URL + "/help");
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setDoOutput(true);
                
                StringBuilder json = new StringBuilder();
                json.append("{");
                json.append("\"player\":\"").append(playerName).append("\",");
                json.append("\"server\":\"").append(serverName).append("\",");
                json.append("\"x\":").append(x).append(",");
                json.append("\"y\":").append(y).append(",");
                json.append("\"z\":").append(z).append(",");
                json.append("\"enemies\":[");
                for (int i = 0; i < enemies.size(); i++) {
                    if (i > 0) json.append(",");
                    json.append("\"").append(enemies.get(i)).append("\"");
                }
                json.append("]");
                json.append("}");
                
                String jsonStr = json.toString();
                
                try (OutputStream os = conn.getOutputStream()) {
                    byte[] input = jsonStr.getBytes(StandardCharsets.UTF_8);
                    os.write(input, 0, input.length);
                }
                
                int responseCode = conn.getResponseCode();
                if (responseCode == 200) {
                    LOGGER.info("Help beacon sent successfully for: " + playerName);
                }
                
            } catch (Exception e) {
                LOGGER.error("Failed to send help beacon", e);
            }
        }).start();
    }

    private void checkBeacons(Minecraft mc) {
        if (!enabled) return;
        LocalPlayer player = mc.player;
        if (player == null) return;
        
        new Thread(() -> {
            try {
                URL url = new URL(BOT_URL + "/beacons");
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                
                int responseCode = conn.getResponseCode();
                
                if (responseCode == 200) {
                    BufferedReader reader = new BufferedReader(
                        new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8)
                    );
                    StringBuilder response = new StringBuilder();
                    String line;
                    while ((line = reader.readLine()) != null) {
                        response.append(line);
                    }
                    reader.close();
                    
                    processBeacons(response.toString(), player);
                }
                
            } catch (Exception e) {
                LOGGER.error("Failed to check beacons", e);
            }
        }).start();
    }

    private void processBeacons(String json, LocalPlayer player) {
        try {
            if (json.contains("\"beacons\":[]")) {
                return;
            }
            
            String myName = player.getGameProfile().name();
            
            int beaconsStart = json.indexOf("[");
            int beaconsEnd = json.lastIndexOf("]");
            if (beaconsStart == -1 || beaconsEnd == -1) return;
            
            String beaconsArray = json.substring(beaconsStart + 1, beaconsEnd);
            String[] beaconObjects = beaconsArray.split("\\},\\{");
            
            for (String beaconStr : beaconObjects) {
                if (beaconStr.trim().isEmpty()) continue;
                
                String playerName = extractJsonValue(beaconStr, "player");
                if (playerName.equals(myName)) continue;
                
                double x = Double.parseDouble(extractJsonValue(beaconStr, "x"));
                double y = Double.parseDouble(extractJsonValue(beaconStr, "y"));
                double z = Double.parseDouble(extractJsonValue(beaconStr, "z"));
                
                String key = playerName + "_" + x + "_" + y + "_" + z;
                
                if (!activeWaypoints.containsKey(key)) {
                    activeWaypoints.put(key, new BeaconWaypoint(playerName, x, y, z));
                    sendFeedback("§c§l[!] " + playerName + " §e§lNEEDS HELP!");
                    sendFeedback("§7Waypoint created at §f" + String.format("%.0f, %.0f, %.0f", x, y, z));
                    
                    // Play alert sound
                    Minecraft mc = Minecraft.getInstance();
                    if (mc.level != null && mc.player != null) {
                        mc.level.playLocalSound(mc.player.getX(), mc.player.getY(), mc.player.getZ(),
                            SoundEvents.NOTE_BLOCK_PLING.value(), SoundSource.PLAYERS, 1.0f, 1.0f, false);
                    }
                }
            }
            
        } catch (Exception e) {
            LOGGER.error("Failed to process beacons", e);
        }
    }

    private String extractJsonValue(String json, String key) {
        String searchKey = "\"" + key + "\":";
        int start = json.indexOf(searchKey);
        if (start == -1) return "";
        
        start += searchKey.length();
        
        while (start < json.length() && Character.isWhitespace(json.charAt(start))) {
            start++;
        }
        
        if (json.charAt(start) == '"') {
            start++;
            int end = json.indexOf('"', start);
            return json.substring(start, end);
        } else {
            int end = start;
            while (end < json.length() && (Character.isDigit(json.charAt(end)) || 
                   json.charAt(end) == '.' || json.charAt(end) == '-')) {
                end++;
            }
            return json.substring(start, end);
        }
    }

    private void updateWaypoints(Minecraft mc) {
        LocalPlayer player = mc.player;
        if (player == null) return;
        
        Iterator<Map.Entry<String, BeaconWaypoint>> iterator = activeWaypoints.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<String, BeaconWaypoint> entry = iterator.next();
            BeaconWaypoint waypoint = entry.getValue();
            
            double distance = Math.sqrt(
                Math.pow(player.getX() - waypoint.x, 2) +
                Math.pow(player.getY() - waypoint.y, 2) +
                Math.pow(player.getZ() - waypoint.z, 2)
            );
            
            if (distance <= 50.0) {
                sendFeedback("§a§lArrived at " + waypoint.playerName + "'s location!");
                iterator.remove();
            }
        }
    }

    private void sendEnemySurveillance(Player enemy) {
        try {
            String enemyName = enemy.getGameProfile().name();
            double x = enemy.getX();
            double y = enemy.getY();
            double z = enemy.getZ();
            
            String message = String.format("🔴 **ENEMY DETECTED:** %s at **%.1f, %.1f, %.1f**", 
                enemyName, x, y, z);
            
            sendWebhook(message);
        } catch (Exception e) {
            LOGGER.error("Failed to send enemy surveillance", e);
        }
    }

    private void sendDangerAlert(Player player, List<Player> nearbyPlayers) {
        try {
            String playerName = player.getGameProfile().name();
            double x = player.getX();
            double y = player.getY();
            double z = player.getZ();
            float health = player.getHealth();
            
            StringBuilder message = new StringBuilder();
            message.append("**🚨 PLAYER IN DANGER 🚨**\n\n");
            message.append("**Player:** ").append(playerName).append("\n");
            message.append("**Health:** ").append(String.format("%.1f", health / 2)).append(" hearts\n");
            message.append("**Coordinates:** ").append(String.format("%.1f, %.1f, %.1f", x, y, z)).append("\n\n");
            
            message.append("**Nearby Players (").append(nearbyPlayers.size()).append("):**\n");
            for (Player nearby : nearbyPlayers) {
                double distance = Math.sqrt(player.distanceToSqr(nearby));
                message.append("- ").append(nearby.getGameProfile().name())
                       .append(" (").append(String.format("%.1fm", distance)).append(" away)\n");
            }
            
            sendWebhook(message.toString());
        } catch (Exception e) {
            LOGGER.error("Failed to send danger alert", e);
        }
    }

    private String getItemName(ItemStack stack) {
        if (stack.isEmpty()) {
            return "None";
        }
        String name = stack.getHoverName().getString();
        int count = stack.getCount();
        if (count > 1) {
            return name + " x" + count;
        }
        return name;
    }

    private void sendWebhook(String content) {
        new Thread(() -> {
            try {
                URL url = new URL(WEBHOOK_URL);
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setDoOutput(true);
                
                String json = "{\"content\": " + escapeJson(content) + "}";
                try (OutputStream os = conn.getOutputStream()) {
                    byte[] input = json.getBytes(StandardCharsets.UTF_8);
                    os.write(input, 0, input.length);
                }
                
                int responseCode = conn.getResponseCode();
                if (responseCode != 204 && responseCode != 200) {
                    LOGGER.warn("Discord webhook returned code: " + responseCode);
                }
            } catch (Exception e) {
                LOGGER.error("Failed to send webhook", e);
            }
        }).start();
    }

    private String escapeJson(String text) {
        return "\"" + text.replace("\\", "\\\\")
                         .replace("\"", "\\\"")
                         .replace("\n", "\\n")
                         .replace("\r", "\\r")
                         .replace("\t", "\\t") + "\"";
    }

    private static class BeaconWaypoint {
        String playerName;
        double x, y, z;
        
        BeaconWaypoint(String playerName, double x, double y, double z) {
            this.playerName = playerName;
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }
}