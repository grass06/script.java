package dev.scriptjava;

import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;

/**
 * A 3D model that stands in the world: {@code model(place, "windmill.bbmodel").size(2)}. Its animation "idle" plays all the time. It
 * goes away with the script.
 */
public final class Model extends ScriptEntity<Model> {
	private final ShownModel shown;
	private PlayerCallback click;

	Model(ScriptRuntime script, Location place, String file) {
		super(script, place, Interaction.class, null);
		shown = script.show(file, this::entity, this::size);
	}

	@Override
	void prepare(Entity entity) {
		// All that matters can change later.
	}

	/** It's only as big as the model when someone can click on it. Otherwise it would be in the way. */
	@Override
	void dress(Entity entity) {
		Interaction box = (Interaction) entity;
		double pixels = click == null ? 0 : size() / Blueprint.BLOCK;
		box.setInteractionWidth((float) (shown.blueprint().width() * pixels));
		box.setInteractionHeight((float) (shown.blueprint().height() * pixels));
		box.setResponsive(click != null);
	}

	@Override
	Model self() {
		return this;
	}

	/** Makes it bigger or smaller. 1 is normal, and 2 is twice as big. */
	@Override
	public Model size(double size) {
		super.size(size);
		return update();
	}

	/**
	 * Plays one of its animations: {@code door.animate("open")}. What happens after that is in Blockbench: play once, hold on the
	 * last frame, or loop. With "idle" it goes back to what it usually does.
	 */
	public Model animate(String animation) {
		shown.animate(animation);
		return this;
	}

	/** Runs when a player right clicks or left clicks on it. */
	public Model onClick(PlayerCallback code) {
		click = code;
		return update();
	}

	@Override
	void clicked(Player player) {
		if (click != null) script.run("model", () -> click.run(player));
	}

	@Override
	public void remove() {
		super.remove();
		shown.remove();
	}
}
