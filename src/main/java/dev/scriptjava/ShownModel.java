package dev.scriptjava;

import dev.scriptjava.Blueprint.Bone;
import dev.scriptjava.Blueprint.End;
import dev.scriptjava.Blueprint.Movement;
import dev.scriptjava.Posture.Placed;
import dev.scriptjava.Posture.Stance;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * A 3D model in the world. Each bone is an item that floats there and looks like this part of the model. They all ride on something
 * that nobody sees, and that goes where the mob goes, or whatever else has the model. The server saves none of them, and when
 * something takes one away, they come back.
 */
final class ShownModel {
	/** How many ticks players see it move from one place to the next. */
	private static final int GLIDE = 3;
	/** Someone who's that much further away than before didn't walk there. */
	private static final double JUMP = 8;
	/** In blocks, for each step. */
	private static final double WALK = 0.02;
	/** It still walks when it stood still for that many ticks. */
	private static final int REST = 4;
	/** The place decides how bright it is, and on the ground that would be the block below. */
	private static final float ABOVE_GROUND = 0.5f;
	private static final float NAME_ABOVE = 0.25f;
	private static final int NAME_WIDTH = 10_000;
	/** Like the game does it with everything that gets hurt. */
	private static final int RED_TICKS = 10;
	private static final Color RED = Color.fromRGB(0xFF8080);
	/** How long the ones of the game lie there when they're dead. */
	private static final int DEATH_TICKS = 20;
	/** How big the shadow is, when it's 1 block wide. */
	private static final float SHADOW = 0.75f;
	private static final int LOOK_TICKS = 20;
	private static final long NEVER = -1000;

	private final ScriptRuntime script;
	private final String file;
	private final Supplier<? extends Entity> owner;
	private final DoubleSupplier size;
	private Posture posture;
	/** In ticks since it's there. */
	private long now;

	/** What the others ride on. Null when it isn't in the world. */
	private ItemDisplay seat;
	/** In the order of the bones, and null for those without anything to see. */
	private final List<ItemDisplay> bones = new ArrayList<>();
	private final List<Transformation> shown = new ArrayList<>();
	/** The game doesn't show the name of someone invisible. Null when there's none. */
	private TextDisplay name;
	private Component nameText;

	/** The feet of whatever it belongs to. Null until that's in the world. */
	private Location place;
	private Stance stance = new Stance(0, 0, 0, 0, 1);
	private long walked = NEVER;
	private long hurt = NEVER;
	private boolean isRed;
	/** NEVER when it's alive. */
	private long died = NEVER;
	/** Whether the mob is gone, and only this is still there. */
	private boolean isAlone;
	private boolean isOver;

	/**
	 * @param owner what it belongs to. That can be another one later, and null while it isn't in the world
	 * @param size how big it is, and 1 is normal
	 * @throws IllegalArgumentException when there's no such model
	 */
	ShownModel(ScriptRuntime script, String file, Supplier<? extends Entity> owner, DoubleSupplier size) {
		this.script = script;
		this.file = file;
		this.owner = owner;
		this.size = size;
		posture = new Posture(PackFolder.current.blueprint(file));
	}

	Blueprint blueprint() {
		return posture.blueprint;
	}

	boolean isOf(Entity entity) {
		return !isAlone && !isOver && entity.equals(owner.get());
	}

	/** Whether it can be forgotten. */
	boolean isOver() {
		return isOver;
	}

	/** Hides the mob that has this model. */
	void cover(LivingEntity mob) {
		script.platform().hide(mob, posture.blueprint.height() / Blueprint.BLOCK);
	}

	/** @param animation "idle" or "walk" for what it usually does */
	void animate(String animation) {
		boolean isUsual = animation.equalsIgnoreCase("idle") || animation.equalsIgnoreCase("walk");
		Movement movement = isUsual ? null : posture.blueprint.movement(animation);
		if (died != NEVER) return;
		if (isUsual) posture.stop(next());
		else posture.play(movement, true, next());
	}

	/** Players already see how it is in the next step. So that's when something else can start. */
	private long next() {
		return now + ScriptModels.STEP;
	}

	/** Something that it does by itself, if it has an animation for that. */
	void react(String animation) {
		if (died == NEVER) posture.react(animation, next());
	}

	void isHurt() {
		hurt = now;
		react("hurt");
	}

	void dies() {
		if (died != NEVER) return;
		died = now;
		Movement death = posture.blueprint.find("death");
		// It doesn't stand up again.
		if (death != null) posture.play(new Movement(death.name(), End.STAY, death.seconds(), death.tracks(), death.sounds()), true, next());
	}

	/** When the mob isn't there any more. A dead one still has to finish that. */
	void leave() {
		if (died == NEVER) remove();
		else isAlone = true;
	}

	void remove() {
		isOver = true;
		hide();
	}

	/** Takes it out of the world. The next step brings it back. */
	private void hide() {
		if (seat == null) return;
		bones.stream().filter(Objects::nonNull).forEach(Entity::remove);
		if (name != null) name.remove();
		seat.remove();
		bones.clear();
		shown.clear();
		name = null;
		seat = null;
	}

	/** Puts everything where it is now. This runs every {@link ScriptModels#STEP} ticks. */
	void step() {
		now += ScriptModels.STEP;
		Entity entity = isAlone ? null : owner.get();
		if (entity == null && !isAlone) {
			hide();
			return;
		}
		if (entity != null) follow(entity);
		if (died != NEVER && now - died >= deathTicks() || isAlone && !isWhole()) {
			remove();
			return;
		}
		if (now % LOOK_TICKS == 0) lookForChanges(entity);

		boolean walks = now - walked <= REST && posture.blueprint.find("walk") != null;
		posture.usual(died != NEVER ? null : walks ? "walk" : "idle", now);
		for (NamespacedKey sound : posture.heard(now, next())) place.getWorld().playSound(place, sound.toString(), 1, 1);
		Location middle = new Location(place.getWorld(), place.getX(), place.getY() + ABOVE_GROUND, place.getZ());
		Location before = isWhole() ? seat.getLocation() : null;
		if (before == null || !before.getWorld().equals(middle.getWorld()) || before.distanceSquared(middle) > JUMP * JUMP) {
			hide();
			show(middle);
		} else {
			if (!before.equals(middle)) seat.teleport(middle);
			if (!seat.getTrackedBy().isEmpty()) pose();
			paint();
		}
		showName(entity != null && entity.isCustomNameVisible() ? entity.customName() : null);
	}

	private void follow(Entity entity) {
		Location here = entity.getLocation();
		if (place != null && place.getWorld().equals(here.getWorld()) && place.distanceSquared(here) > WALK * WALK) walked = now;
		place = here;
		float before = stance.size();
		float size = (float) this.size.getAsDouble();
		stance = entity instanceof LivingEntity mob
				? new Stance(mob.getBodyYaw(), Location.normalizeYaw(mob.getYaw() - mob.getBodyYaw()), mob.getPitch(), 0, size)
				: new Stance(entity.getYaw(), 0, 0, 0, size);
		if (size == before || seat == null) return;
		seat.setShadowRadius(shadow());
		if (name != null) name.setTransformation(aboveHead());
	}

	private long deathTicks() {
		Movement death = posture.blueprint.find("death");
		return death == null ? DEATH_TICKS : Math.max(DEATH_TICKS, death.ticks());
	}

	/** Someone can change the model while it's in the world. */
	private void lookForChanges(Entity entity) {
		Blueprint newest = PackFolder.current.known(file);
		if (newest != null && !newest.version().equals(posture.blueprint.version())) {
			posture = posture.with(newest);
			hide();
		}
		// Other plugins can make it visible again, and it can get a sword.
		if (entity instanceof LivingEntity mob) cover(mob);
	}

	private boolean isWhole() {
		return seat != null && seat.isValid() && (name == null || name.isValid()) && bones.stream().allMatch(bone -> bone == null || bone.isValid());
	}

	private void show(Location middle) {
		List<Placed> placed = posture.at(now, stance());
		isRed = isRedNow();
		seat = script.platform().spawn(middle, ItemDisplay.class, made -> {
			made.setPersistent(false);
			made.setTeleportDuration(GLIDE);
			made.setShadowRadius(shadow());
		});
		for (int i = 0; i < placed.size(); i++) {
			Bone bone = posture.blueprint.bones().get(i);
			Transformation there = transformation(bone, placed.get(i));
			shown.add(there);
			bones.add(bone.look() == null ? null : ride(ItemDisplay.class, made -> {
				made.setItemStack(item(bone));
				made.setInterpolationDuration(ScriptModels.STEP);
				made.setTransformation(there);
			}));
		}
	}

	private <D extends Display> D ride(Class<D> type, Consumer<D> prepare) {
		D display = script.platform().spawn(seat.getLocation(), type, made -> {
			made.setPersistent(false);
			prepare.accept(made);
		});
		seat.addPassenger(display);
		return display;
	}

	/** Only for the ones that are alive. */
	private float shadow() {
		return owner.get() instanceof LivingEntity ? posture.blueprint.width() / Blueprint.BLOCK * SHADOW * stance.size() : 0;
	}

	/** One that dies falls over like the ones of the game: first fast, and then it lies there. */
	private Stance stance() {
		if (died == NEVER || posture.blueprint.find("death") != null) return stance;
		float part = Math.min(1, (float) Math.sqrt(Math.max(0, now - died - 1) / (float) DEATH_TICKS * 1.6f));
		return new Stance(stance.yaw(), stance.headYaw(), stance.headPitch(), 90 * part, stance.size());
	}

	/** Bones only get what changed. They'll be there in the next step, so it's how it should be then. */
	private void pose() {
		List<Placed> placed = posture.at(next(), stance());
		for (int i = 0; i < placed.size(); i++) {
			ItemDisplay bone = bones.get(i);
			if (bone == null) continue;
			Transformation next = transformation(posture.blueprint.bones().get(i), placed.get(i));
			if (isSame(shown.get(i), next)) continue;
			shown.set(i, next);
			bone.setInterpolationDelay(0);
			bone.setTransformation(next);
		}
	}

	/** The game shows items the other way around: their north looks to the south. */
	private static Transformation transformation(Bone bone, Placed placed) {
		Vector3f at = new Vector3f(placed.at()).div(Blueprint.BLOCK);
		Quaternionf turn = placed.turn();
		return new Transformation(new Vector3f(-at.x, at.y - ABOVE_GROUND, -at.z), new Quaternionf(-turn.x, turn.y, -turn.z, turn.w),
				new Vector3f(placed.size()).mul(bone.scale()), new Quaternionf());
	}

	private static boolean isSame(Transformation one, Transformation other) {
		return one.getTranslation().distanceSquared(other.getTranslation()) < 1e-7 && one.getScale().distanceSquared(other.getScale()) < 1e-7
				&& Math.abs(product(one.getLeftRotation(), other.getLeftRotation())) > 1 - 1e-6;
	}

	/** 1 or -1 when both are the same. JOML can do that too, but in newer versions of the game its method isn't the same any more. */
	private static float product(Quaternionf one, Quaternionf other) {
		return one.x * other.x + one.y * other.y + one.z * other.z + one.w * other.w;
	}

	private boolean isRedNow() {
		return now - hurt < RED_TICKS || died != NEVER && posture.blueprint.find("death") == null;
	}

	private void paint() {
		if (isRed == isRedNow()) return;
		isRed = !isRed;
		for (int i = 0; i < bones.size(); i++) if (bones.get(i) != null) bones.get(i).setItemStack(item(posture.blueprint.bones().get(i)));
	}

	private ItemStack item(Bone bone) {
		return script.platform().itemLike(bone.look(), isRed ? RED : null);
	}

	/** @param text null for none */
	private void showName(Component text) {
		if (text == null) {
			if (name != null) name.remove();
			name = null;
		} else if (name == null) {
			name = ride(TextDisplay.class, made -> {
				made.text(text);
				made.setLineWidth(NAME_WIDTH);
				made.setBillboard(Display.Billboard.CENTER);
				made.setTransformation(aboveHead());
			});
		} else if (!text.equals(nameText)) {
			name.text(text);
		}
		nameText = text;
	}

	private Transformation aboveHead() {
		float height = posture.blueprint.height() / Blueprint.BLOCK * stance.size() + NAME_ABOVE - ABOVE_GROUND;
		return new Transformation(new Vector3f(0, height, 0), new Quaternionf(), new Vector3f(1), new Quaternionf());
	}
}
