package dev.scriptjava;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.World;

/**
 * A smooth way through places, always with the same speed. Players see it like they'd stand there, so the camera is as high as
 * their eyes.
 */
final class CameraPath {
	private static final double EYES = 1.62;
	/** Turning that much takes as long as flying one block. It only counts when the camera hardly moves. */
	private static final double DEGREES_PER_BLOCK = 15;
	/** So many pieces are measured between two places. */
	private static final int PIECES = 32;
	/** Two places that are closer are the same. */
	private static final double SAME = 1.0E-4;

	private final World world;
	/** The camera looks there all the time. Null to look like the places do. */
	private final Location target;
	/** x, y, z, yaw and pitch of every place. The yaw can be more than 180, so that it never jumps. */
	private final List<double[]> points = new ArrayList<>();
	/** How long the way is from the start to the end of every piece. */
	private final double[] lengths;

	CameraPath(List<Location> places, Location target) {
		if (places.isEmpty()) throw new IllegalArgumentException("A cutscene needs at least one place.");
		this.target = target;
		world = worldOf(places.getFirst());
		for (Location place : places) add(place);
		if (target != null) check(target);
		lengths = new double[(points.size() - 1) * PIECES + 1];
		double[] before = points.getFirst();
		for (int i = 1; i < lengths.length; i++) {
			double[] now = point(i / (double) PIECES);
			lengths[i] = lengths[i - 1] + distance(before, now);
			before = now;
		}
	}

	private static World worldOf(Location place) {
		if (place.getWorld() == null) throw new IllegalArgumentException("This place has no world. Is the world's name right?");
		return place.getWorld();
	}

	private void check(Location place) {
		if (!worldOf(place).equals(world)) {
			throw new IllegalArgumentException("Those places are in different worlds: " + world.getName() + " and " + place.getWorld().getName() + ".");
		}
	}

	private void add(Location place) {
		check(place);
		double[] point = {place.getX(), place.getY() + EYES, place.getZ(), place.getYaw(), place.getPitch()};
		if (!points.isEmpty()) {
			double[] last = points.getLast();
			point[3] = last[3] + Location.normalizeYaw((float) (point[3] - last[3]));
			if (distance(last, point) < SAME) return;
		}
		points.add(point);
	}

	/** In blocks, or how long the camera turns if that's more. */
	private double distance(double[] from, double[] to) {
		double way = Math.sqrt(square(to[0] - from[0]) + square(to[1] - from[1]) + square(to[2] - from[2]));
		if (target != null) return way;
		return Math.max(way, Math.max(Math.abs(to[3] - from[3]), Math.abs(to[4] - from[4])) / DEGREES_PER_BLOCK);
	}

	private static double square(double number) {
		return number * number;
	}

	/** @param part how much of the time is over, from 0 to 1 */
	Location at(double part) {
		double[] point = point(positionAfter(part * lengths[lengths.length - 1]));
		Location place = new Location(world, point[0], point[1], point[2], Location.normalizeYaw((float) point[3]), (float) Math.clamp(point[4], -90, 90));
		return target == null ? place : place.setDirection(target.toVector().subtract(place.toVector()));
	}

	/** 1.5 is in the middle between the second and the third place. */
	private double positionAfter(double length) {
		int found = Arrays.binarySearch(lengths, length);
		int next = found >= 0 ? found : -found - 1;
		if (next == 0) return 0;
		if (next >= lengths.length) return points.size() - 1;
		double piece = lengths[next] - lengths[next - 1];
		return (next - 1 + (piece == 0 ? 0 : (length - lengths[next - 1]) / piece)) / PIECES;
	}

	/** A Catmull-Rom curve. The roots of the distances are what keeps it from making loops. */
	private double[] point(double position) {
		int start = Math.min((int) position, points.size() - 2);
		if (start < 0) return points.getFirst();
		double[] from = points.get(start);
		double[] to = points.get(start + 1);
		double[] before = start > 0 ? points.get(start - 1) : beyond(to, from);
		double[] after = start + 2 < points.size() ? points.get(start + 2) : beyond(from, to);
		double first = Math.sqrt(distance(before, from));
		double middle = Math.sqrt(distance(from, to));
		double last = Math.sqrt(distance(to, after));
		double t = position - start;
		double[] point = new double[from.length];
		for (int i = 0; i < point.length; i++) {
			double way = to[i] - from[i];
			double leaves = way + middle * ((from[i] - before[i]) / first - (to[i] - before[i]) / (first + middle));
			double arrives = way + middle * ((after[i] - to[i]) / last - (after[i] - from[i]) / (middle + last));
			point[i] = from[i] + t * (leaves + t * (3 * way - 2 * leaves - arrives + t * (leaves + arrives - 2 * way)));
		}
		return point;
	}

	/** As far behind the second one as the first one is before it. */
	private static double[] beyond(double[] from, double[] to) {
		double[] point = new double[from.length];
		for (int i = 0; i < point.length; i++) point[i] = 2 * to[i] - from[i];
		return point;
	}
}
