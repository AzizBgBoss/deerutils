import java.io.*;
import java.security.SecureRandom;
import java.util.*;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import org.bukkit.*;
import org.bukkit.block.*;
import org.bukkit.command.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

public class DeerUtils extends JavaPlugin implements Listener {
    private static final String WORLD = "login_world";
    // order in which /setuppad asks for the signs: 0-9, then ENTER, then DEL
    private static final String[] KEYS = {"0","1","2","3","4","5","6","7","8","9","ENTER","DEL"};

    private static class Session {
        String pin = "", first = null;
        long lastPunch = 0;
    }
    private static class Setup {
        Location spawn;
        List<Block> signs = new ArrayList<Block>();
    }

    private final Map<String, Session> locked = new HashMap<String, Session>();
    private final Map<String, Setup> setups = new HashMap<String, Setup>();
    private final Map<String, Long> reports = new HashMap<String, Long>();

    public void onEnable() {
        new File(getDataFolder(), "players").mkdirs();
        new File(getDataFolder(), "pending").mkdirs();
        loadWorld();
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().scheduleSyncRepeatingTask(this, new Runnable() {
            public void run() {
                World w = getServer().getWorld(WORLD);
                if (w == null) return;
                w.setTime(6000);
                w.setStorm(false);
                w.setThundering(false);
            }
        }, 0L, 100L);
        for (Player p : getServer().getOnlinePlayers()) lock(p);
    }

    public void onDisable() {}

    // ---------- world ----------

    private World loadWorld() {
        WorldCreator c = new WorldCreator(WORLD);
        c.generator(new ChunkGenerator() {
            public byte[] generate(World w, Random r, int x, int z) { return new byte[32768]; }
            public Location getFixedSpawnLocation(World w, Random r) { return new Location(w, 0.5, 65, 0.5); }
        });
        World w = getServer().createWorld(c);
        w.setSpawnFlags(false, false);
        w.setPVP(false);
        return w;
    }

    // ---------- files ----------

    private File file(String dir, Player p) {
        return new File(getDataFolder(), dir + "/" + p.getName().toLowerCase() + ".yml");
    }
    private File padFile() { return new File(getDataFolder(), "pad.yml"); }
    private boolean padReady() { return padFile().exists(); }

    private boolean save(YamlConfiguration y, File f) {
        try { y.save(f); return true; }
        catch (IOException e) { System.out.println("[DeerUtils] Cannot save " + f + ": " + e); return false; }
    }

    private void putLoc(YamlConfiguration y, String k, Location l) {
        y.set(k + ".world", l.getWorld().getName());
        y.set(k + ".x", l.getX());
        y.set(k + ".y", l.getY());
        y.set(k + ".z", l.getZ());
        y.set(k + ".yaw", (double) l.getYaw());
        y.set(k + ".pitch", (double) l.getPitch());
    }
    private Location getLoc(YamlConfiguration y, String k) {
        World w = getServer().getWorld(y.getString(k + ".world", ""));
        if (w == null) return null;
        return new Location(w, y.getDouble(k + ".x"), y.getDouble(k + ".y"), y.getDouble(k + ".z"),
            (float) y.getDouble(k + ".yaw"), (float) y.getDouble(k + ".pitch"));
    }

    // item as "slot;id;amount;durability;ench=level,ench=level"
    private List<String> pack(ItemStack[] items) {
        List<String> out = new ArrayList<String>();
        for (int i = 0; i < items.length; i++) {
            ItemStack s = items[i];
            if (s == null || s.getTypeId() == 0) continue;
            StringBuilder b = new StringBuilder(i + ";" + s.getTypeId() + ";" + s.getAmount() + ";" + s.getDurability() + ";");
            for (Map.Entry<Enchantment, Integer> e : s.getEnchantments().entrySet())
                b.append(e.getKey().getId()).append('=').append(e.getValue()).append(',');
            out.add(b.toString());
        }
        return out;
    }
    private ItemStack[] unpack(List<String> list, int size) {
        ItemStack[] items = new ItemStack[size];
        for (String line : list) {
            String[] a = line.split(";", -1);
            ItemStack s = new ItemStack(Integer.parseInt(a[1]), Integer.parseInt(a[2]), Short.parseShort(a[3]));
            for (String e : a[4].split(",")) {
                if (e.length() == 0) continue;
                String[] kv = e.split("=");
                s.addUnsafeEnchantment(Enchantment.getById(Integer.parseInt(kv[0])), Integer.parseInt(kv[1]));
            }
            items[Integer.parseInt(a[0])] = s;
        }
        return items;
    }

    // ---------- lock / unlock ----------

    private void log(Player p, String event) {
        String ip = p.getAddress() == null ? "?" : p.getAddress().getAddress().getHostAddress();
        try {
            PrintWriter w = new PrintWriter(new FileWriter(new File(getDataFolder(), "logins.log"), true));
            w.println(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date())
                + " " + p.getName() + " " + ip + " " + event);
            w.close();
        } catch (IOException e) { System.out.println("[DeerUtils] " + e); }
    }

    private void lock(final Player p) {
        if (!padReady()) return;
        File f = file("pending", p);
        if (!f.exists()) { // never overwrite an existing backup
            YamlConfiguration y = new YamlConfiguration();
            putLoc(y, "loc", p.getLocation());
            y.set("gamemode", p.getGameMode().name());
            y.set("health", p.getHealth());
            y.set("food", p.getFoodLevel());
            y.set("saturation", (double) p.getSaturation());
            y.set("inv", pack(p.getInventory().getContents()));
            y.set("armor", pack(p.getInventory().getArmorContents()));
            if (!save(y, f)) {
                p.kickPlayer("Login error, please check discord.gg/RhvMAqNSeQ");
                return;
            }
        }
        p.getInventory().clear();
        p.getInventory().setArmorContents(new ItemStack[4]);
        p.setGameMode(GameMode.SURVIVAL);
        p.setHealth(20);
        p.setFoodLevel(20);
        p.setSaturation(20);
        final Session session = new Session();
        locked.put(p.getName(), session);
        log(p, "JOIN");
        getServer().getScheduler().scheduleSyncDelayedTask(this, new Runnable() {
            public void run() { // only if still the same, unfinished login
                if (locked.get(p.getName()) != session || !p.isOnline()) return;
                log(p, "TIMEOUT");
                p.kickPlayer("Login timed out (5 min)");
            }
        }, 5 * 60 * 20L);
        for (Player o : getServer().getOnlinePlayers()) {
            if (o == p) continue;
            o.hidePlayer(p);
            p.hidePlayer(o);
        }
        getServer().getScheduler().scheduleSyncDelayedTask(this, new Runnable() {
            public void run() {
                if (!p.isOnline() || !locked.containsKey(p.getName())) return;
                restoreSigns();
                p.teleport(padSpawn());
                if (file("players", p).exists())
                {
                    p.sendMessage(ChatColor.YELLOW + "Punch your PIN, then ENTER");
                    p.sendMessage(ChatColor.RED + "If you forgot your PIN, please check discord.gg/RhvMAqNSeQ");
                }
                else
                {
                    p.sendMessage(ChatColor.YELLOW + "Punch your new PIN (6-16 digits), then ENTER");
                    p.sendMessage(ChatColor.RED + "Don't forget your PIN!");
                }
            }
        }, 2L);
    }

    private void unlock(Player p) {
        File f = file("pending", p);
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        if (y.getString("loc.world") == null) {
            p.kickPlayer("Backup unreadable, please check discord.gg/RhvMAqNSeQ");
            return;
        }
        // items given by plugins while locked (e.g. newbie kit)
        ItemStack[] extra = p.getInventory().getContents();
        p.getInventory().setContents(unpack(y.getStringList("inv"), 36));
        p.getInventory().setArmorContents(unpack(y.getStringList("armor"), 4));
        for (ItemStack s : extra)
            if (s != null && s.getTypeId() != 0) p.getInventory().addItem(s);
        p.setGameMode(GameMode.valueOf(y.getString("gamemode", "SURVIVAL")));
        p.setHealth(Math.max(1, Math.min(20, y.getInt("health", 20))));
        p.setFoodLevel(y.getInt("food", 20));
        p.setSaturation((float) y.getDouble("saturation", 5));
        locked.remove(p.getName());
        Location to = getLoc(y, "loc");
        if (to == null || to.getWorld().getName().equals(WORLD))
            to = getServer().getWorlds().get(0).getSpawnLocation();
        p.teleport(to);
        p.saveData();
        f.delete();
        log(p, "LOGIN OK");
        for (Player o : getServer().getOnlinePlayers()) {
            if (o == p || locked.containsKey(o.getName())) continue;
            o.showPlayer(p);
            p.showPlayer(o);
        }
        p.sendMessage(ChatColor.GREEN + "Logged in!");
    }

    // ---------- pad ----------

    private Location padSpawn() {
        return getLoc(YamlConfiguration.loadConfiguration(padFile()), "spawn");
    }

    private String keyAt(Block b) {
        if (!b.getWorld().getName().equals(WORLD) || !padReady()) return null;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(padFile());
        for (String k : KEYS)
            if (y.getInt("signs." + k + ".x") == b.getX() && y.getInt("signs." + k + ".y") == b.getY()
                    && y.getInt("signs." + k + ".z") == b.getZ()) return k;
        return null;
    }

    private void restoreSigns() {
        World w = getServer().getWorld(WORLD);
        YamlConfiguration y = YamlConfiguration.loadConfiguration(padFile());
        for (String k : KEYS) {
            String s = "signs." + k;
            Block b = w.getBlockAt(y.getInt(s + ".x"), y.getInt(s + ".y"), y.getInt(s + ".z"));
            b.setTypeIdAndData(y.getInt(s + ".type"), (byte) y.getInt(s + ".data"), false);
            BlockState st = b.getState();
            if (!(st instanceof Sign)) continue;
            List<String> lines = y.getStringList(s + ".lines");
            for (int i = 0; i < 4 && i < lines.size(); i++) ((Sign) st).setLine(i, lines.get(i));
            st.update();
        }
    }

    private void setupPunch(Player p, Setup s, Block b) {
        if (!b.getWorld().getName().equals(WORLD) || !(b.getState() instanceof Sign) || s.signs.contains(b)) {
            p.sendMessage(ChatColor.RED + "Punch a new sign in " + WORLD);
            return;
        }
        s.signs.add(b);
        if (s.signs.size() < KEYS.length) {
            p.sendMessage("Now punch: " + KEYS[s.signs.size()]);
            return;
        }
        YamlConfiguration y = new YamlConfiguration();
        putLoc(y, "spawn", s.spawn);
        for (int i = 0; i < KEYS.length; i++) {
            Block x = s.signs.get(i);
            String k = "signs." + KEYS[i];
            y.set(k + ".x", x.getX());
            y.set(k + ".y", x.getY());
            y.set(k + ".z", x.getZ());
            y.set(k + ".type", x.getTypeId());
            y.set(k + ".data", (int) x.getData());
            y.set(k + ".lines", Arrays.asList(((Sign) x.getState()).getLines()));
        }
        setups.remove(p.getName());
        p.sendMessage(save(y, padFile()) ? ChatColor.GREEN + "Pad saved. Login is now required on join."
            : ChatColor.RED + "Could not save the pad, check console");
    }

    private void press(Player p, String key) {
        Session s = locked.get(p.getName());
        long now = System.currentTimeMillis();
        if (now - s.lastPunch < 250) return;
        s.lastPunch = now;
        if (key.equals("DEL")) {
            if (s.pin.length() > 0) s.pin = s.pin.substring(0, s.pin.length() - 1);
        } else if (!key.equals("ENTER")) {
            if (s.pin.length() < 16) s.pin += key;
        } else {
            enter(p, s);
            return;
        }
        p.sendMessage("PIN: " + "****************".substring(0, s.pin.length()));
    }

    private void enter(Player p, Session s) {
        String pin = s.pin;
        s.pin = "";
        File f = file("players", p);
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        if (!f.exists()) {
            if (pin.length() < 6) {
                p.sendMessage(ChatColor.RED + "At least 6 digits");
            } else if (s.first == null) {
                s.first = pin;
                p.sendMessage(ChatColor.YELLOW + "Punch it again, then ENTER");
            } else if (!s.first.equals(pin)) {
                s.first = null;
                p.sendMessage(ChatColor.RED + "No match, start again");
            } else {
                byte[] salt = new byte[16];
                new SecureRandom().nextBytes(salt);
                y.set("salt", hex(salt));
                y.set("hash", hash(pin, salt));
                y.set("lastLogin", now());
                log(p, "NEW PIN");
                if (save(y, f)) unlock(p);
                else p.sendMessage(ChatColor.RED + "Could not save, please check discord.gg/RhvMAqNSeQ");
            }
            return;
        }
        if (hash(pin, unhex(y.getString("salt"))).equals(y.getString("hash"))) {
            y.set("fails", 0);
            y.set("strikes", 0);
            String last = y.getString("lastLogin");
            int wrong = y.getInt("wrongSince", 0);
            y.set("lastLogin", now());
            y.set("wrongSince", 0);
            save(y, f);
            unlock(p);
            if (last != null) {
                p.sendMessage(ChatColor.GRAY + "Last login: " + last.substring(0, 16) + ago(last));
                p.sendMessage(wrong == 0 ? ChatColor.GRAY + "No wrong PIN attempts since then"
                    : ChatColor.RED + "" + wrong + " wrong PIN attempts since then");
            }
            return;
        }
        log(p, "WRONG PIN");
        y.set("wrongSince", y.getInt("wrongSince", 0) + 1);
        int fails = y.getInt("fails", 0) + 1;
        if (fails < 5) {
            y.set("fails", fails);
            save(y, f);
            p.sendMessage(ChatColor.RED + "Wrong PIN (" + (5 - fails) + " left)");
            return;
        }
        // 1, 2, 4 ... 64, then 120 minutes
        int strikes = y.getInt("strikes", 0);
        int minutes = Math.min(1 << Math.min(strikes, 7), 120);
        y.set("fails", 0);
        y.set("strikes", strikes + 1);
        y.set("lockedUntil", "" + (System.currentTimeMillis() + minutes * 60000L));
        save(y, f);
        log(p, "LOCKED OUT " + minutes + " min");
        p.kickPlayer("Too many wrong PINs, wait " + minutes + " min");
    }

    private static String now() {
        return new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date());
    }

    // " (3 days ago)"; older saved times have no seconds
    private static String ago(String when) {
        try {
            String format = when.length() > 16 ? "yyyy-MM-dd HH:mm:ss" : "yyyy-MM-dd HH:mm";
            long sec = Math.max(0, (System.currentTimeMillis()
                - new java.text.SimpleDateFormat(format).parse(when).getTime()) / 1000);
            long[] size = {31536000, 2592000, 604800, 86400, 3600, 60, 1};
            String[] unit = {"year", "month", "week", "day", "hour", "minute", "second"};
            int i = 0;
            while (i < 6 && sec < size[i]) i++;
            long n = sec / size[i];
            return " (" + n + " " + unit[i] + (n == 1 ? "" : "s") + " ago)";
        } catch (java.text.ParseException e) { return ""; }
    }

    private static String hash(String pin, byte[] salt) {
        try {
            return hex(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(new PBEKeySpec(pin.toCharArray(), salt, 50000, 256)).getEncoded());
        } catch (Exception e) { throw new RuntimeException(e); }
    }
    private static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02x", x & 0xff));
        return s.toString();
    }
    private static byte[] unhex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return b;
    }

    // ---------- commands ----------

    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (cmd.getName().equalsIgnoreCase("report")) return report(sender, args);
        if (!sender.isOp() && !(sender instanceof ConsoleCommandSender)) {
            sender.sendMessage(ChatColor.RED + "OPs only");
            return true;
        }
        if (cmd.getName().equalsIgnoreCase("resetpin")) {
            if (args.length != 1 || !args[0].matches("[A-Za-z0-9_]{1,16}")) return false;
            File f = new File(getDataFolder(), "players/" + args[0].toLowerCase() + ".yml");
            sender.sendMessage(f.delete() ? "PIN reset for " + args[0] : "No PIN found for " + args[0]);
            return true;
        }
        if (!(sender instanceof Player)) {
            sender.sendMessage("Run this in-game");
            return true;
        }
        Player p = (Player) sender;
        if (cmd.getName().equalsIgnoreCase("setuplogin")) {
            File marker = new File(getDataFolder(), "world.created");
            World w = loadWorld();
            if (!marker.exists()) {
                w.getBlockAt(0, 64, 0).setType(Material.DIRT);
                try { marker.createNewFile(); }
                catch (IOException e) { System.out.println("[DeerUtils] " + e); }
            }
            p.teleport(new Location(w, 0.5, 65, 0.5));
        } else {
            if (!p.getWorld().getName().equals(WORLD)) {
                p.sendMessage(ChatColor.RED + "Use /setuplogin first");
                return true;
            }
            Setup s = new Setup();
            s.spawn = p.getLocation();
            setups.put(p.getName(), s);
            p.sendMessage("Players will spawn where you stand. Now punch: 0");
        }
        return true;
    }

    // mails the report to every OP in ops.txt through Essentials
    private boolean report(CommandSender sender, String[] args) {
        if (!(sender instanceof Player) || args.length == 0) return false;
        Player p = (Player) sender;
        StringBuilder m = new StringBuilder("[Report]");
        for (String a : args) m.append(' ').append(a);
        if (m.length() > 90) { // long chat lines kick OptiCraft
            p.sendMessage(ChatColor.RED + "Too long, keep it under 80 characters");
            return true;
        }
        Long last = reports.get(p.getName());
        if (last != null && System.currentTimeMillis() - last < 60000) {
            p.sendMessage(ChatColor.RED + "Wait a minute before reporting again");
            return true;
        }
        reports.put(p.getName(), System.currentTimeMillis());
        for (OfflinePlayer op : getServer().getOperators())
            p.performCommand("mail send " + op.getName() + " " + m);
        return true;
    }

    // ---------- events ----------

    private boolean isLocked(Player p) { return locked.containsKey(p.getName()); }

    @EventHandler
    public void onLogin(PlayerLoginEvent e) {
        File f = file("players", e.getPlayer());
        String until = YamlConfiguration.loadConfiguration(f).getString("lockedUntil");
        if (!f.exists() || until == null) return;
        long left = Long.parseLong(until) - System.currentTimeMillis();
        if (left > 0)
            e.disallow(PlayerLoginEvent.Result.KICK_OTHER,
                "Too many wrong PINs, wait " + (left + 59999) / 60000 + " min");
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent e) {
        for (Player o : getServer().getOnlinePlayers())
            if (isLocked(o)) e.getPlayer().hidePlayer(o);
        lock(e.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        if (locked.remove(e.getPlayer().getName()) != null) log(e.getPlayer(), "LEFT BEFORE LOGIN");
        setups.remove(e.getPlayer().getName());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteract(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        Setup s = setups.get(p.getName());
        boolean punch = e.getAction() == org.bukkit.event.block.Action.LEFT_CLICK_BLOCK;
        if (s != null && punch) {
            e.setCancelled(true);
            setupPunch(p, s, e.getClickedBlock());
        } else if (isLocked(p)) {
            e.setCancelled(true);
            if (!punch) return;
            String k = keyAt(e.getClickedBlock());
            if (k != null) press(p, k);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBreak(BlockBreakEvent e) {
        Player p = e.getPlayer();
        if (isLocked(p) || setups.containsKey(p.getName())
                || (e.getBlock().getWorld().getName().equals(WORLD) && !p.isOp()))
            e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlace(BlockPlaceEvent e) {
        Player p = e.getPlayer();
        if (isLocked(p) || (e.getBlock().getWorld().getName().equals(WORLD) && !p.isOp()))
            e.setCancelled(true);
    }

    @EventHandler
    public void onExplode(EntityExplodeEvent e) {
        if (e.getLocation().getWorld().getName().equals(WORLD)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(PlayerChatEvent e) {
        if (isLocked(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onCommandUse(PlayerCommandPreprocessEvent e) {
        if (isLocked(e.getPlayer())) {
            e.setCancelled(true);
            e.setMessage("/deerutils_blocked");
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrop(PlayerDropItemEvent e) {
        if (isLocked(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPickup(PlayerPickupItemEvent e) {
        if (isLocked(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onEntityUse(PlayerInteractEntityEvent e) {
        if (isLocked(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player && isLocked((Player) e.getEntity())) e.setCancelled(true);
        if (e instanceof EntityDamageByEntityEvent) {
            Object d = ((EntityDamageByEntityEvent) e).getDamager();
            if (d instanceof Player && isLocked((Player) d)) e.setCancelled(true);
        }
    }

    @EventHandler
    public void onFood(FoodLevelChangeEvent e) {
        if (e.getEntity() instanceof Player && isLocked((Player) e.getEntity())) e.setCancelled(true);
    }

    @EventHandler
    public void onMove(PlayerMoveEvent e) {
        if (isLocked(e.getPlayer()) && e.getTo().getWorld().getName().equals(WORLD) && e.getTo().getY() < 0)
            e.setTo(padSpawn());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onRespawn(PlayerRespawnEvent e) {
        if (isLocked(e.getPlayer())) e.setRespawnLocation(padSpawn());
    }

    // if another plugin teleports a locked player out, remember that destination for after login
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onTeleport(PlayerTeleportEvent e) {
        Player p = e.getPlayer();
        if (!isLocked(p) || e.getTo().getWorld().getName().equals(WORLD)) return;
        e.setCancelled(true);
        File f = file("pending", p);
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        putLoc(y, "loc", e.getTo());
        save(y, f);
    }
}
