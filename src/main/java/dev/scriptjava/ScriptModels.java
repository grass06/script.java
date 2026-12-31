package dev.scriptjava;

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

/** The 3D models of one script that are in the world: the ones of its mobs and NPCs, and those that only stand there. */
final class ScriptModels {
	/** How many ticks there are between two steps. */
	static final int STEP = 2;

	/** Of all scripts. */
	private static final Set<ScriptModels> RUNNING = new CopyOnWriteArraySet<>();

	private final List<ShownModel> all = new ArrayList<>();

	ScriptModels(ScriptRuntime script) {
		RUNNING.add(this);
		script.every("models", STEP, _ -> {
			all.removeIf(ShownModel::isOver);
			List.copyOf(all).forEach(model -> script.run("model", model::step));
		});
	}

	void add(ShownModel model) {
		all.add(model);
	}

	void removeAll() {
		RUNNING.remove(this);
		all.forEach(ShownModel::remove);
		all.clear();
	}

	/** The one of a mob, whichever script made it. Null when it has none. */
	static ShownModel of(Entity entity) {
		return RUNNING.stream().flatMap(models -> models.all.stream()).filter(model -> model.isOf(entity)).findFirst().orElse(null);
	}

	/** Shows mobs again that nobody could see any more, because the script with their 3D model is gone. */
	static void watch(Platform platform, Listener owner) {
		platform.listen(owner, EntityAddToWorldEvent.class, EventPriority.MONITOR, event -> {
			// What isn't saved goes together with its script.
			if (event.getEntity() instanceof LivingEntity mob && mob.isPersistent() && ScriptMob.ALL.of(mob.getPersistentDataContainer()) == null) {
				platform.unhide(mob);
			}
		});
	}
}
