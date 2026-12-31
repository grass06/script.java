package dev.scriptjava;

import java.util.Comparator;
import java.util.List;
import java.util.function.DoubleFunction;
import org.joml.Vector3f;

/** Three numbers that change while an animation plays, for example how a bone is turned. What's between them is like in Blockbench. */
final class Keyframes {
	/** How it goes on from a keyframe to the next one. */
	enum Way { LINEAR, SMOOTH, BEZIER, STEP }

	/** How a curve leaves a keyframe on both sides: how many seconds away its handle is, and how much higher. */
	record Handles(Vector3f leftTime, Vector3f left, Vector3f rightTime, Vector3f right) {}

	/**
	 * @param time in seconds
	 * @param before what it gets to
	 * @param after where it goes on from there. Mostly that's the same
	 * @param handles null when it's no curve
	 */
	record Key(double time, Vector3f before, Vector3f after, Way way, Handles handles) {
		private boolean isJump() {
			return !before.equals(after);
		}
	}

	/** Blockbench thinks that times are the same when they're closer than that. */
	private static final double SAME = 1 / 1200.0;

	/** By time. */
	private final List<Key> keys;
	private final boolean isLoop;
	/** Null when they always have the same numbers. */
	private final DoubleFunction<List<Key>> formulas;

	/** @param keys at least one */
	Keyframes(List<Key> keys, boolean isLoop) {
		this.keys = keys.stream().sorted(Comparator.comparingDouble(Key::time)).toList();
		this.isLoop = isLoop;
		formulas = null;
	}

	/** @param formulas what the keyframes are at a time. Their numbers change while it goes from one to the next */
	Keyframes(DoubleFunction<List<Key>> formulas, boolean isLoop) {
		keys = List.of();
		this.isLoop = isLoop;
		this.formulas = formulas;
	}

	/** Whether it's always these numbers. */
	boolean isAlways(float number) {
		Vector3f all = new Vector3f(number);
		return formulas == null && keys.stream().allMatch(key -> key.before.equals(all) && key.after.equals(all));
	}

	/** @param time in seconds */
	Vector3f at(double time) {
		if (formulas != null) return new Keyframes(formulas.apply(time), isLoop).at(time);
		int next = 0;
		while (next < keys.size() && keys.get(next).time < time - SAME) next++;
		if (next == keys.size()) return keys.getLast().after;
		Key after = keys.get(next);
		if (next == 0 || after.time <= time + SAME) return after.before;
		Key before = keys.get(next - 1);
		if (before.way == Way.STEP) return before.after;
		double part = (time - before.time) / (after.time - before.time);
		if (before.way == Way.LINEAR && (after.way == Way.LINEAR || after.way == Way.STEP)) {
			return new Vector3f(before.after).lerp(after.before, (float) part);
		}
		if (before.way == Way.SMOOTH || after.way == Way.SMOOTH) return smooth(next, part);
		return curve(before, after, part);
	}

	/** Goes through all points without corners. The ones around the two that it's between also count. */
	private Vector3f smooth(int next, double part) {
		Key before = keys.get(next - 1);
		Key after = keys.get(next);
		// In a loop, the last keyframe is the first one again.
		boolean goesRound = isLoop && keys.size() >= 3;
		Key first = next >= 2 ? keys.get(next - 2) : goesRound ? keys.get(keys.size() - 2) : null;
		Key last = next + 1 < keys.size() ? keys.get(next + 1) : goesRound ? keys.get(1) : null;
		Vector3f from = first == null || before.isJump() ? before.after : first.after;
		Vector3f to = last == null || after.isJump() ? after.before : last.before;
		Vector3f found = new Vector3f();
		for (int i = 0; i < 3; i++) found.setComponent(i, spline(part, from.get(i), before.after.get(i), after.before.get(i), to.get(i)));
		return found;
	}

	/** A Catmull-Rom spline. */
	private static float spline(double t, float p0, float p1, float p2, float p3) {
		double start = (p2 - p0) / 2.0;
		double end = (p3 - p1) / 2.0;
		return (float) ((2 * p1 - 2 * p2 + start + end) * t * t * t + (-3 * p1 + 3 * p2 - 2 * start - end) * t * t + start * t + p1);
	}

	private static Vector3f curve(Key before, Key after, double part) {
		double length = after.time - before.time;
		Handles start = before.way == Way.BEZIER ? before.handles : null;
		Handles end = after.way == Way.BEZIER ? after.handles : null;
		Vector3f found = new Vector3f();
		for (int i = 0; i < 3; i++) {
			// From 0 to 1, and a handle can't be behind the other keyframe.
			double x1 = start == null ? 0 : Math.clamp(start.rightTime.get(i) / length, 0, 1);
			double x2 = end == null ? 1 : 1 + Math.clamp(end.leftTime.get(i) / length, -1, 0);
			double y1 = before.after.get(i) + (start == null ? 0 : start.right.get(i));
			double y2 = after.before.get(i) + (end == null ? 0 : end.left.get(i));
			double low = 0;
			double high = 1;
			for (int step = 0; step < 20; step++) {
				double middle = (low + high) / 2;
				if (bezier(middle, 0, x1, x2, 1) < part) low = middle;
				else high = middle;
			}
			found.setComponent(i, (float) bezier(low, before.after.get(i), y1, y2, after.before.get(i)));
		}
		return found;
	}

	private static double bezier(double t, double p0, double p1, double p2, double p3) {
		double rest = 1 - t;
		return rest * rest * rest * p0 + 3 * rest * rest * t * p1 + 3 * rest * t * t * p2 + t * t * t * p3;
	}
}
