package dev.scriptjava;

import dev.scriptjava.Blueprint.Bone;
import dev.scriptjava.Blueprint.End;
import dev.scriptjava.Blueprint.Movement;
import dev.scriptjava.Blueprint.Track;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.NamespacedKey;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Where the bones of one 3D model are. It knows which animations play: one that goes on all the time, like walking, and maybe an
 * action on top of it. When they change, the bones move from one to the other for a moment.
 */
final class Posture {
	/**
	 * What the mob does that has this model. The numbers are like the game has them.
	 *
	 * @param yaw where its body looks
	 * @param headYaw how much more its head is turned than its body
	 * @param headPitch 90 when it looks down
	 * @param fall how far it fell over, and 90 when it lies on its side
	 * @param size 1 is normal
	 */
	record Stance(float yaw, float headYaw, float headPitch, float fall, float size) {}

	/** A bone in pixels and seen from the middle of the model's bottom, like in Blockbench. */
	record Placed(Vector3f at, Quaternionf turn, Vector3f size) {}

	/** What an animation makes of a bone. */
	private record Moved(Quaternionf turn, Vector3f move, Vector3f size) {
		Moved to(Moved other, float part) {
			return new Moved(new Quaternionf(turn).slerp(other.turn, part), new Vector3f(move).lerp(other.move, part), new Vector3f(size).lerp(other.size, part));
		}
	}

	/** How many ticks it takes from one animation to the next. */
	private static final int CHANGE = 4;

	final Blueprint blueprint;
	/** Null when it just stands there. */
	private Movement usual;
	private long usualStart;
	/** Null when there's none. */
	private Movement action;
	private long actionStart;
	/** Whether a script said so. */
	private boolean isWanted;
	/** How the bones were when the animations changed. Null when they never did. */
	private List<Moved> before;
	private long changed;
	/** Whether someone saw it already. Until then there's nothing to move from. */
	private boolean isShown;

	Posture(Blueprint blueprint) {
		this.blueprint = blueprint;
	}

	/** The same for a model that someone just changed. */
	Posture with(Blueprint newest) {
		Posture next = new Posture(newest);
		next.usual = usual == null ? null : newest.find(usual.name());
		next.usualStart = usualStart;
		next.action = action == null ? null : newest.find(action.name());
		next.actionStart = actionStart;
		next.isWanted = isWanted;
		return next;
	}

	/** What it does all the time from now on. It stands still with null, and when it has no animation with this name. */
	void usual(String name, long now) {
		Movement next = name == null ? null : blueprint.find(name);
		if (next == usual) return;
		change(now);
		usual = next;
		usualStart = now;
	}

	/** @param isWanted whether a script said so */
	void play(Movement movement, boolean isWanted, long now) {
		change(now);
		action = movement;
		actionStart = now;
		this.isWanted = isWanted;
	}

	/** Something that happens by itself, if there's an animation for it. What a script wants is more important. */
	void react(String name, long now) {
		Movement movement = blueprint.find(name);
		if (movement != null && !(isWanted && isBusy(now))) play(movement, false, now);
	}

	/** Back to what it usually does. */
	void stop(long now) {
		if (action == null) return;
		change(now);
		action = null;
	}

	/** The sounds of everything that plays, from one moment to another one. */
	List<NamespacedKey> heard(long from, long to) {
		List<NamespacedKey> all = new ArrayList<>();
		if (action != null) all.addAll(action.heard(from - actionStart, to - actionStart, action.end() == End.AGAIN));
		if (usual != null) all.addAll(usual.heard(from - usualStart, to - usualStart, usual.end() != End.STAY));
		return all;
	}

	boolean isBusy(long now) {
		return action != null && !action.isOver(now - actionStart);
	}

	private void change(long now) {
		if (!isShown) return;
		before = moved(now);
		changed = now;
	}

	/** Compared with their own places. */
	private List<Moved> moved(long now) {
		if (action != null && action.isOver(now - actionStart)) {
			long end = actionStart + action.ticks();
			List<Moved> last = blended(end);
			action = null;
			before = last;
			changed = end;
		}
		return blended(now);
	}

	private List<Moved> blended(long now) {
		float part = before == null ? 1 : (now - changed) / (float) CHANGE;
		List<Moved> all = new ArrayList<>();
		for (int i = 0; i < blueprint.bones().size(); i++) {
			Moved next = moved(i, now);
			all.add(part >= 1 ? next : before.get(i).to(next, Math.max(0, part)));
		}
		return all;
	}

	private Moved moved(int bone, long now) {
		Track track = action == null ? null : action.tracks().get(bone);
		double time = track == null ? 0 : action.at(now - actionStart);
		if (track == null && usual != null) {
			track = usual.tracks().get(bone);
			// Nobody stops breathing, also when Blockbench thinks that it's only once.
			time = usual.end() == End.STAY ? usual.at(now - usualStart) : usual.again(now - usualStart);
		}
		Vector3f turn = new Vector3f(blueprint.bones().get(bone).turn());
		if (track != null && track.turn() != null) turn.add(track.turn().at(time));
		return new Moved(Blueprint.turned(turn), track == null || track.move() == null ? new Vector3f() : track.move().at(time),
				track == null || track.size() == null ? new Vector3f(1) : track.size().at(time));
	}

	/** All bones at this moment, in their order. */
	List<Placed> at(long now, Stance stance) {
		isShown = true;
		List<Moved> moved = moved(now);
		Placed all = new Placed(new Vector3f(), new Quaternionf().rotateY(radians(-stance.yaw)).rotateZ(radians(stance.fall)), new Vector3f(stance.size));
		Quaternionf look = new Quaternionf().rotateY(radians(-stance.headYaw)).rotateX(radians(-stance.headPitch));
		List<Placed> placed = new ArrayList<>();
		for (int i = 0; i < moved.size(); i++) {
			Bone bone = blueprint.bones().get(i);
			Moved own = moved.get(i);
			Placed parent = bone.parent() < 0 ? all : placed.get(bone.parent());
			Vector3f at = bone.start().turn().transform(new Vector3f(bone.place()).add(own.move)).add(bone.start().at());
			Quaternionf turn = new Quaternionf(parent.turn).mul(bone.start().turn());
			if (bone.isHead()) turn.mul(look);
			placed.add(new Placed(parent.turn.transform(at.mul(parent.size)).add(parent.at), turn.mul(own.turn), new Vector3f(own.size).mul(parent.size)));
		}
		return placed;
	}

	private static float radians(float degrees) {
		return (float) Math.toRadians(degrees);
	}
}
