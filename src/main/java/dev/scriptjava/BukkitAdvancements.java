package dev.scriptjava;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.scriptjava.Advancements.Look;
import io.papermc.paper.advancement.AdvancementDisplay;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.GameRules;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * Tells the games of players about advancements that the server itself doesn't know. Paper's API has nothing for that. Toasts need it
 * too, because the game only has them for advancements.
 */
final class BukkitAdvancements implements Advancements.Sender, Toasts.Sender {
	private static final String ADVANCEMENTS = "net.minecraft.advancements.";
	private static final String PACKET = "net.minecraft.network.protocol.game.ClientboundUpdateAdvancementsPacket";
	/** With the dot, no script can have one with this name. */
	private static final String TOAST = "toast.";

	/**
	 * What the game wants to have about one.
	 *
	 * @param requirements all things that can be done for it
	 * @param parts how many steps each of them counts
	 */
	private record Prepared(Object id, Object added, Object requirements, List<Integer> parts) {}

	/** A toast is an advancement that's gone again right after the player got it. */
	@Override
	public void send(Player to, ItemStack icon, Component text, AdvancementDisplay.Frame frame) throws ReflectiveOperationException {
		Object toast = prepare(new Look(TOAST, null, icon, text, Component.empty(), frame, ScriptAdvancement.USUAL_BACKGROUND, 1, 0, 0));
		send(to, List.of(toast), List.of(), Map.of(toast, 1), true);
		send(to, List.of(), List.of(TOAST), Map.of(), false);
	}

	@Override
	public Object prepare(Look look) throws ReflectiveOperationException {
		List<Integer> parts = parts(look.steps());
		Object id = id(look.name());
		Object advancement = read(write(look, parts));
		Object holder = Class.forName(ADVANCEMENTS + "AdvancementHolder").getConstructors()[0].newInstance(id, advancement);
		// Each of them once is enough to count, and the game knows the whole list.
		List<List<String>> each = new ArrayList<>();
		for (int i = 0; i < parts.size(); i++) each.add(List.of(partName(i)));
		Object requirements = Class.forName(ADVANCEMENTS + "AdvancementRequirements").getConstructor(List.class).newInstance(each);
		return new Prepared(id, positioned(holder, advancement, look), requirements, parts);
	}

	@Override
	public void send(Player to, List<Object> added, List<String> removed, Map<Object, Integer> progress, boolean hasToasts) throws ReflectiveOperationException {
		List<Object> advancements = added.stream().map(one -> ((Prepared) one).added).toList();
		Set<Object> gone = new HashSet<>();
		for (String name : removed) gone.add(id(name));
		Map<Object, Object> done = new HashMap<>();
		for (Map.Entry<Object, Integer> one : progress.entrySet()) {
			Prepared of = (Prepared) one.getKey();
			done.put(of.id, progress(of, one.getValue()));
		}
		Object player = to.getClass().getMethod("getHandle").invoke(to);
		Object connection = player.getClass().getField("connection").get(player);
		connection.getClass().getMethod("send", Class.forName("net.minecraft.network.protocol.Packet"))
				.invoke(connection, packet(advancements, gone, done, hasToasts));
	}

	@Override
	public void tellEveryone(Player player, Component message) {
		if (Boolean.TRUE.equals(player.getWorld().getGameRuleValue(GameRules.SHOW_ADVANCEMENT_MESSAGES))) Bukkit.getServer().sendMessage(message);
	}

	/**
	 * The game counts the things in a list that are done, and one can be in there more than once. So with things that count 1, 2,
	 * 4, 8 and so on, a few are enough for every number.
	 */
	static List<Integer> parts(int steps) {
		List<Integer> parts = new ArrayList<>();
		int left = steps;
		for (int part = 1; left > 0; part *= 2) {
			parts.add(Math.min(part, left));
			left -= part;
		}
		return parts;
	}

	/** Which of those are this many steps together. */
	static List<Integer> partsOf(int steps, List<Integer> parts) {
		List<Integer> found = new ArrayList<>();
		int left = steps;
		for (int i = parts.size() - 1; i >= 0; i--) {
			if (parts.get(i) > left) continue;
			left -= parts.get(i);
			found.add(i);
		}
		return found;
	}

	private static String partName(int part) {
		return String.valueOf(part);
	}

	private static NamespacedKey key(String name) {
		return new NamespacedKey(Marks.NAMESPACE, "advancements/" + name);
	}

	private static Object id(String name) throws ReflectiveOperationException {
		return Class.forName("org.bukkit.craftbukkit.util.CraftNamespacedKey").getMethod("toMinecraft", NamespacedKey.class).invoke(null, key(name));
	}

	/** Like in the files of a data pack. */
	private static JsonObject write(Look look, List<Integer> parts) {
		JsonObject display = new JsonObject();
		display.add("icon", icon(look.icon()));
		display.add("title", GsonComponentSerializer.gson().serializeToTree(look.title()));
		display.add("description", GsonComponentSerializer.gson().serializeToTree(look.text()));
		display.addProperty("frame", look.frame().name().toLowerCase(Locale.ROOT));
		display.addProperty("announce_to_chat", false);
		JsonObject criteria = new JsonObject();
		JsonArray requirements = new JsonArray();
		for (int i = 0; i < parts.size(); i++) {
			JsonObject trigger = new JsonObject();
			trigger.addProperty("trigger", "minecraft:impossible");
			criteria.add(partName(i), trigger);
			JsonArray one = new JsonArray();
			one.add(partName(i));
			for (int count = 0; count < parts.get(i); count++) requirements.add(one);
		}
		JsonObject all = new JsonObject();
		if (look.before() == null) display.addProperty("background", look.background());
		else all.addProperty("parent", key(look.before()).asString());
		all.add("display", display);
		all.add("criteria", criteria);
		all.add("requirements", requirements);
		return all;
	}

	@SuppressWarnings("deprecation")
	private static JsonObject icon(ItemStack item) {
		return Bukkit.getUnsafe().serializeItemAsJson(item);
	}

	private static Object read(JsonElement json) throws ReflectiveOperationException {
		Class<?> jsonOps = Class.forName("com.mojang.serialization.JsonOps");
		Class<?> anyOps = Class.forName("com.mojang.serialization.DynamicOps");
		Class<?> servers = Class.forName("net.minecraft.server.MinecraftServer");
		Object registries = servers.getMethod("registryAccess").invoke(servers.getMethod("getServer").invoke(null));
		Object ops = Class.forName("net.minecraft.core.HolderLookup$Provider").getMethod("createSerializationContext", anyOps)
				.invoke(registries, jsonOps.getField("INSTANCE").get(null));
		Object codec = Class.forName(ADVANCEMENTS + "Advancement").getField("CODEC").get(null);
		Object result = Class.forName("com.mojang.serialization.Decoder").getMethod("parse", anyOps, Object.class).invoke(codec, ops, json);
		return Class.forName("com.mojang.serialization.DataResult").getMethod("getOrThrow").invoke(result);
	}

	/** Since 26.3 the packet says where each one is. Before, the advancement itself knew it. */
	private static Object positioned(Object holder, Object advancement, Look look) throws ReflectiveOperationException {
		float x = (float) look.column();
		float y = (float) look.row();
		for (Class<?> inside : Class.forName(PACKET).getClasses()) {
			if (inside.getSimpleName().equals("PositionedAdvancement")) return inside.getConstructors()[0].newInstance(holder, x, y);
		}
		Object display = ((Optional<?>) advancement.getClass().getMethod("display").invoke(advancement)).orElseThrow();
		display.getClass().getMethod("setLocation", float.class, float.class).invoke(display, x, y);
		return holder;
	}

	private static Object progress(Prepared of, int steps) throws ReflectiveOperationException {
		Class<?> type = Class.forName(ADVANCEMENTS + "AdvancementProgress");
		Object progress = type.getConstructor().newInstance();
		type.getMethod("update", of.requirements.getClass()).invoke(progress, of.requirements);
		Method grant = type.getMethod("grantProgress", String.class);
		for (int part : partsOf(steps, of.parts)) grant.invoke(progress, partName(part));
		return progress;
	}

	private static Object packet(List<Object> added, Set<Object> removed, Map<Object, Object> progress, boolean hasToasts) throws ReflectiveOperationException {
		for (Constructor<?> constructor : Class.forName(PACKET).getConstructors()) {
			if (constructor.getParameterCount() == 5) return constructor.newInstance(false, added, removed, progress, hasToasts);
		}
		throw new NoSuchMethodException(PACKET);
	}
}
