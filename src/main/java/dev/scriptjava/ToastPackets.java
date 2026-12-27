package dev.scriptjava;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.papermc.paper.advancement.AdvancementDisplay;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * The game only has toasts for advancements, and Paper's API has nothing for them. So this tells one player about an
 * advancement that they just got, and right after that it's gone again. The server itself never knows about it.
 */
final class ToastPackets implements Toasts.Sender {
	private static final String ADVANCEMENTS = "net.minecraft.advancements.";
	private static final String PACKET = "net.minecraft.network.protocol.game.ClientboundUpdateAdvancementsPacket";
	private static final NamespacedKey NAME = new NamespacedKey(Marks.NAMESPACE, "toast");
	/** The only thing to do for it. */
	private static final String DONE = "done";

	@Override
	public void send(Player to, ItemStack icon, Component text, AdvancementDisplay.Frame frame) throws ReflectiveOperationException {
		Object id = Class.forName("org.bukkit.craftbukkit.util.CraftNamespacedKey").getMethod("toMinecraft", NamespacedKey.class).invoke(null, NAME);
		Object advancement = read(write(icon, text, frame));
		Object holder = Class.forName(ADVANCEMENTS + "AdvancementHolder").getConstructors()[0].newInstance(id, advancement);
		Object player = to.getClass().getMethod("getHandle").invoke(to);
		Object connection = player.getClass().getField("connection").get(player);
		Method send = connection.getClass().getMethod("send", Class.forName("net.minecraft.network.protocol.Packet"));
		// It takes away the last one first. Otherwise a second one wouldn't be new.
		send.invoke(connection, packet(List.of(positioned(holder)), Set.of(id), Map.of(id, done(advancement))));
		send.invoke(connection, packet(List.of(), Set.of(id), Map.of()));
	}

	/** Like in the files of a data pack. */
	private static JsonObject write(ItemStack icon, Component text, AdvancementDisplay.Frame frame) {
		JsonObject display = new JsonObject();
		display.add("icon", icon(icon));
		display.add("title", GsonComponentSerializer.gson().serializeToTree(text));
		display.addProperty("description", "");
		display.addProperty("frame", frame.name().toLowerCase(Locale.ROOT));
		display.addProperty("announce_to_chat", false);
		// Nobody sees it, but newer versions want one.
		display.addProperty("background", "minecraft:gui/advancements/backgrounds/stone");
		JsonObject trigger = new JsonObject();
		trigger.addProperty("trigger", "minecraft:impossible");
		JsonObject criteria = new JsonObject();
		criteria.add(DONE, trigger);
		JsonObject all = new JsonObject();
		all.add("display", display);
		all.add("criteria", criteria);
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

	private static Object done(Object advancement) throws ReflectiveOperationException {
		Class<?> type = Class.forName(ADVANCEMENTS + "AdvancementProgress");
		Object requirements = advancement.getClass().getMethod("requirements").invoke(advancement);
		Object progress = type.getConstructor().newInstance();
		type.getMethod("update", requirements.getClass()).invoke(progress, requirements);
		type.getMethod("grantProgress", String.class).invoke(progress, DONE);
		return progress;
	}

	/** Since 26.3 the packet says where each one is in the list, and not the advancement itself. */
	private static Object positioned(Object holder) throws ReflectiveOperationException {
		for (Class<?> inside : Class.forName(PACKET).getClasses()) {
			if (inside.getSimpleName().equals("PositionedAdvancement")) return inside.getConstructors()[0].newInstance(holder, 0f, 0f);
		}
		return holder;
	}

	private static Object packet(List<Object> added, Set<Object> removed, Map<Object, Object> progress) throws ReflectiveOperationException {
		for (Constructor<?> constructor : Class.forName(PACKET).getConstructors()) {
			if (constructor.getParameterCount() == 5) return constructor.newInstance(false, added, removed, progress, true);
		}
		throw new NoSuchMethodException(PACKET);
	}
}
