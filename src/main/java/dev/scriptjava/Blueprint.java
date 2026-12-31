package dev.scriptjava;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.bukkit.NamespacedKey;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * A 3D model that's ready for the world: its bones, what's on them and how they move. All places are in pixels, and 0 is the middle of
 * its bottom. Its front is the north.
 *
 * @param version another one when the file changed
 * @param file what scripts call it, like "golem.bbmodel"
 * @param bones what a bone hangs on always comes first
 * @param movements its animations by their names
 * @param width when nothing moves, and the height too
 */
record Blueprint(String version, String file, List<Bone> bones, Map<String, Movement> movements, float width, float height) {
	/** How many pixels are a block. */
	static final int BLOCK = 16;

	/** A place and a direction, seen from something else. */
	record Frame(Vector3f at, Quaternionf turn) {
		static final Frame START = new Frame(new Vector3f(), new Quaternionf());

		/** Of something that's in here, seen from where this one is seen from. */
		Frame inside(Frame other) {
			return new Frame(turn.transform(new Vector3f(other.at)).add(at), new Quaternionf(turn).mul(other.turn));
		}
	}

	/**
	 * A box with pictures on its sides.
	 *
	 * @param middle also where it turns
	 * @param light from 0 to 15, for what shines in the dark
	 * @param shade the side that it's as bright as, or null for the usual light
	 */
	record Cube(Frame middle, Vector3f size, int light, String shade, List<Face> faces) {
		/** The same one, seen from what this is seen from. */
		Cube in(Frame frame) {
			return new Cube(frame.inside(middle), size, light, shade, faces);
		}
	}

	/**
	 * @param side like "north"
	 * @param corners of what's on it in the picture: left, top, right and bottom, from 0 to 16
	 * @param turn 0, 90, 180 or 270 degrees
	 * @param picture the number of the picture
	 */
	record Face(String side, float[] corners, int turn, int picture) {}

	/**
	 * A part that moves on its own. The first one is for everything that never moves.
	 *
	 * @param parent the number of the one that it hangs on, or -1
	 * @param start where it is on that one, with everything in between that never moves
	 * @param place the point where it turns, seen from the start
	 * @param turn in degrees, when no animation plays
	 * @param isHead whether it looks where a mob looks
	 * @param look what it is in the resource pack, or null when there's nothing to see
	 * @param scale how much bigger it is than in the resource pack. Nothing can be bigger than 3 blocks there
	 */
	record Bone(String name, int parent, Frame start, Vector3f place, Vector3f turn, boolean isHead, List<Cube> cubes, NamespacedKey look, float scale) {
		/** Where it is on its parent when no animation plays. */
		Frame rest() {
			return start.inside(new Frame(place, turned(turn)));
		}
	}

	/** What happens at the end of an animation. */
	enum End { NORMAL, STAY, AGAIN }

	/** A sound in an animation. */
	record Moment(double seconds, NamespacedKey sound) {}

	/**
	 * An animation.
	 *
	 * @param seconds how long it is
	 * @param tracks what it does with a bone, by the number of the bone
	 */
	record Movement(String name, End end, double seconds, Map<Integer, Track> tracks, List<Moment> sounds) {
		private static final double TICKS = 20;

		boolean isOver(long ticks) {
			return end == End.NORMAL && ticks / TICKS >= seconds;
		}

		/** How long it is in ticks. */
		long ticks() {
			return (long) Math.ceil(seconds * TICKS);
		}

		/** Which moment of it that is. */
		double at(long ticks) {
			return end == End.AGAIN ? again(ticks) : Math.clamp(ticks / TICKS, 0, seconds);
		}

		/** The same when it always starts again. One without a length only has formulas, and those go on and on. */
		double again(long ticks) {
			double time = Math.max(0, ticks / TICKS);
			return seconds > 0 ? time % seconds : time;
		}

		/**
		 * Its sounds from one moment to another one, without the other one.
		 *
		 * @param isAgain whether it always starts again
		 */
		List<NamespacedKey> heard(long from, long to, boolean isAgain) {
			boolean isLoop = isAgain && seconds > 0;
			double before = isLoop ? again(from) : from / TICKS;
			double after = isLoop ? again(to) : to / TICKS;
			return sounds.stream().filter(sound -> {
				// One at the very end would come too late.
				double at = Math.min(sound.seconds, Math.max(0, seconds - 0.001));
				return before < after ? at >= before && at < after : at >= before || at < after;
			}).map(Moment::sound).toList();
		}
	}

	/** How a bone is turned, moved and made bigger. Null for what stays the same. */
	record Track(Keyframes turn, Keyframes move, Keyframes size) {}

	/** For something that's only one piece, like an item. */
	static Blueprint of(String file, NamespacedKey look) {
		// The middle of an item is half a block above the ground.
		Bone all = new Bone("", -1, Frame.START, new Vector3f(0, BLOCK / 2f, 0), new Vector3f(), false, List.of(), look, 1);
		return new Blueprint(look.toString(), file, List.of(all), Map.of(), BLOCK, BLOCK);
	}

	/** @param degrees around x first, then y and then z, like in Blockbench */
	static Quaternionf turned(Vector3f degrees) {
		return new Quaternionf().rotationZYX((float) Math.toRadians(degrees.z), (float) Math.toRadians(degrees.y), (float) Math.toRadians(degrees.x));
	}

	boolean hasHead() {
		return bones.stream().anyMatch(Bone::isHead);
	}

	/** All cubes where they are when no animation plays. */
	List<Cube> whole() {
		List<Frame> frames = new ArrayList<>();
		List<Cube> all = new ArrayList<>();
		for (Bone bone : bones) {
			Frame frame = bone.parent < 0 ? bone.rest() : frames.get(bone.parent).inside(bone.rest());
			frames.add(frame);
			bone.cubes.forEach(cube -> all.add(cube.in(frame)));
		}
		return all;
	}

	/** The same without its cubes. Only the resource pack needs those. */
	Blueprint withoutCubes() {
		return new Blueprint(version, file, bones.stream()
				.map(bone -> new Bone(bone.name, bone.parent, bone.start, bone.place, bone.turn, bone.isHead, List.of(), bone.look, bone.scale)).toList(), movements, width, height);
	}

	/**
	 * Null when it has no animation with this name. Small and big letters are the same, and for one with a long name like
	 * "animation.golem.walk" its last part is enough.
	 */
	Movement find(String name) {
		Movement same = movements.get(name);
		if (same != null) return same;
		String end = "." + name;
		return movements.values().stream().filter(movement -> movement.name.regionMatches(true, movement.name.length() - end.length(), end, 0, end.length()))
				.findFirst().orElse(null);
	}

	/** @throws IllegalArgumentException when it has no animation with this name */
	Movement movement(String name) {
		Movement found = find(name);
		if (found != null) return found;
		throw new IllegalArgumentException(file + " has no animation \"" + name + "\"." + (movements.isEmpty() ? " It has none at all."
				: movements.keySet().stream().collect(Collectors.joining(", ", " It has ", "."))));
	}
}
