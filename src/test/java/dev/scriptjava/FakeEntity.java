package dev.scriptjava;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.projectiles.ProjectileSource;

/** A mob, a mannequin or something else that a script put in the world. It remembers what was changed about it. */
final class FakeEntity implements InvocationHandler {
	/** By the names of the methods: "customName" or "setGravity". */
	final Map<String, Object> changes = new HashMap<>();
	Location place;
	boolean there = true;
	double health = 20;
	double mostHealth = 20;
	/** Who killed it, or null. */
	Player killer;
	/** When it's an arrow. */
	ProjectileSource shooter;
	double size = 1;
	/** In ticks. */
	int age;
	/** Whether a player is near enough to see it. */
	boolean isSeen = true;
	final List<FakeEntity> riders = new ArrayList<>();
	private final Class<? extends Entity> type;
	private final Entity entity;
	private final UUID id = UUID.randomUUID();
	private final FakeData data = new FakeData();

	FakeEntity(Class<? extends Entity> type, Location place) {
		this.type = type;
		this.place = place.clone();
		entity = FakeWorld.proxy(type, this);
	}

	Entity entity() {
		return entity;
	}

	@Override
	public Object invoke(Object proxy, Method method, Object[] args) {
		switch (method.getName()) {
			case "getShooter" -> {
				return shooter;
			}
			case "isValid" -> {
				return there;
			}
			case "getType" -> {
				return Stream.of(EntityType.values()).filter(each -> each.getEntityClass() == type).findFirst().orElseThrow();
			}
			case "getHealth" -> {
				return Math.max(0, health);
			}
			case "isDead" -> {
				return !there || health <= 0;
			}
			case "getKiller" -> {
				return killer;
			}
			case "getUniqueId" -> {
				return id;
			}
			case "isPersistent" -> {
				return !Boolean.FALSE.equals(changes.get("setPersistent"));
			}
			case "getWidth" -> {
				return 0.6;
			}
			case "getHeight" -> {
				return 1.95;
			}
			case "getPersistentDataContainer" -> {
				return data.container();
			}
			case "remove" -> {
				there = false;
				return null;
			}
			case "addPassenger" -> {
				if (Proxy.getInvocationHandler(args[0]) instanceof FakeEntity rider) riders.add(rider);
				else ((FakeSender) Proxy.getInvocationHandler(args[0])).vehicle = entity;
				return true;
			}
			case "teleport" -> {
				place = ((Location) args[0]).clone();
				riders.forEach(rider -> rider.place = place.clone());
				return true;
			}
			case "getTicksLived" -> {
				return age;
			}
			case "getTrackedBy" -> {
				return isSeen ? Set.of(FakeSender.player("Viewer").player()) : Set.of();
			}
			case "getBodyYaw" -> {
				return changes.getOrDefault("setBodyYaw", place.getYaw());
			}
			case "isCustomNameVisible" -> {
				return changes.getOrDefault("setCustomNameVisible", false);
			}
			case "getName" -> {
				return type.getSimpleName();
			}
			case "setRotation" -> {
				place.setYaw((float) args[0]);
				place.setPitch((float) args[1]);
				return null;
			}
			case "setFacingDirection" -> {
				changes.put("side", args[0]);
				return true;
			}
			case "setItem" -> {
				changes.put("item", args[0].toString());
				return null;
			}
			case "getYaw" -> {
				return place.getYaw();
			}
			case "getPitch" -> {
				return place.getPitch();
			}
			case "getLocation", "getEyeLocation" -> {
				return place.clone();
			}
			case "getWorld" -> {
				return place.getWorld();
			}
			case "getX" -> {
				return place.getX();
			}
			case "getY" -> {
				return place.getY();
			}
			case "getZ" -> {
				return place.getZ();
			}
			case "equals" -> {
				return proxy == args[0];
			}
			case "hashCode" -> {
				return System.identityHashCode(proxy);
			}
			case "toString" -> {
				return type.getSimpleName();
			}
			default -> {
				// Some have a getter with the same name, like customName.
				if (args == null && changes.containsKey(method.getName())) return changes.get(method.getName());
				if (method.getReturnType() != void.class || args != null && args.length != 1) throw new UnsupportedOperationException(method.toString());
				changes.put(method.getName(), args == null ? true : args[0]);
				return null;
			}
		}
	}
}
