package dev.scriptjava;

import java.util.function.BiConsumer;
import org.bukkit.NamespacedKey;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.util.BlockVector;

/** The names of what a chunk or a file remembers about single blocks, like "script.java:model/1_64_-3". */
final class PlaceKeys {
	private PlaceKeys() {}

	/** @param what like "model" */
	static NamespacedKey of(String what, int x, int y, int z) {
		return new NamespacedKey(Marks.NAMESPACE, what + "/" + x + "_" + y + "_" + z);
	}

	/** Goes through all blocks that it remembers something of this kind about. */
	static void forEach(PersistentDataContainer data, String what, BiConsumer<BlockVector, NamespacedKey> code) {
		if (data.isEmpty()) return;
		for (NamespacedKey key : data.getKeys()) {
			if (!key.getNamespace().equals(Marks.NAMESPACE) || !key.getKey().startsWith(what + "/")) continue;
			String[] place = key.getKey().substring(what.length() + 1).split("_");
			code.accept(new BlockVector(Integer.parseInt(place[0]), Integer.parseInt(place[1]), Integer.parseInt(place[2])), key);
		}
	}
}
