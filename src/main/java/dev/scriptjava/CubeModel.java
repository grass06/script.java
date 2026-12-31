package dev.scriptjava;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.scriptjava.Blueprint.Cube;
import dev.scriptjava.Blueprint.Face;
import java.util.List;
import java.util.TreeSet;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Writes cubes as a 3D model that the game can read. */
final class CubeModel {
	/** The middle of a block in such a model. */
	static final float MIDDLE = 8;
	/** How far away from the middle a corner can be. */
	private static final float LONGEST = 24;
	/** Closer to it, a turn by 90 degrees can't be told from its neighbours. */
	private static final double STRAIGHT = 0.999999;

	private CubeModel() {}

	/** How often smaller cubes have to be so that they fit in a model with their point 0 in the middle. At least 1. */
	static float scale(List<Cube> cubes) {
		Vector3f far = new Vector3f();
		for (Cube cube : cubes) far.max(new Vector3f(cube.size()).absolute().div(2).add(new Vector3f(cube.middle().at()).absolute()));
		return Math.max(1, Math.max(far.x, Math.max(far.y, far.z)) / LONGEST);
	}

	/** The lowest and the highest corner of a box around all of them. */
	static Vector3f[] around(List<Cube> cubes) {
		Vector3f lowest = new Vector3f(Float.POSITIVE_INFINITY);
		Vector3f highest = new Vector3f(Float.NEGATIVE_INFINITY);
		for (Cube cube : cubes) {
			for (int corner = 0; corner < 8; corner++) {
				Vector3f place = new Vector3f((corner & 1) - 0.5f, (corner >> 1 & 1) - 0.5f, (corner >> 2) - 0.5f).mul(cube.size());
				cube.middle().turn().transform(place).add(cube.middle().at());
				lowest.min(place);
				highest.max(place);
			}
		}
		return new Vector3f[] {lowest, highest};
	}

	/** The same cubes in another size, and then somewhere else. */
	static List<Cube> placed(List<Cube> cubes, float size, Vector3f away) {
		return cubes.stream().map(cube -> new Cube(new Blueprint.Frame(new Vector3f(cube.middle().at()).mul(size).add(away), cube.middle().turn()),
				new Vector3f(cube.size()).mul(size), cube.light(), cube.shade(), cube.faces())).toList();
	}

	/**
	 * @param cubes around the point 0
	 * @param pictures what the name of each picture starts with, and its number comes after that
	 * @param isTinted whether the item can give it another color
	 */
	static JsonObject write(List<Cube> cubes, String pictures, boolean isTinted) {
		JsonObject textures = new JsonObject();
		TreeSet<Integer> used = new TreeSet<>();
		JsonArray elements = new JsonArray();
		for (Cube cube : cubes) {
			elements.add(element(cube, isTinted));
			cube.faces().forEach(face -> used.add(face.picture()));
		}
		for (int picture : used) textures.addProperty(String.valueOf(picture), pictures + picture);
		// What flies around when it breaks.
		if (!used.isEmpty()) textures.addProperty("particle", pictures + used.first());
		JsonObject model = new JsonObject();
		model.add("textures", textures);
		model.add("elements", elements);
		return model;
	}

	private static JsonObject element(Cube cube, boolean isTinted) {
		Vector3f middle = new Vector3f(cube.middle().at()).add(MIDDLE, MIDDLE, MIDDLE);
		Vector3f half = new Vector3f(cube.size()).div(2);
		JsonObject element = new JsonObject();
		element.add("from", numbers(new Vector3f(middle).sub(half)));
		element.add("to", numbers(new Vector3f(middle).add(half)));
		double[] turn = degrees(cube.middle().turn());
		if (turn[0] != 0 || turn[1] != 0 || turn[2] != 0) {
			JsonObject rotation = new JsonObject();
			rotation.add("origin", numbers(middle));
			for (int i = 0; i < 3; i++) rotation.addProperty("xyz".substring(i, i + 1), turn[i]);
			element.add("rotation", rotation);
		}
		if (cube.light() > 0) element.addProperty("light_emission", cube.light());
		if (cube.shade() != null) element.addProperty("shade_direction_override", cube.shade());
		JsonObject faces = new JsonObject();
		for (Face face : cube.faces()) {
			JsonObject side = new JsonObject();
			JsonArray corners = new JsonArray();
			for (float corner : face.corners()) corners.add(rounded(corner));
			side.add("uv", corners);
			if (face.turn() != 0) side.addProperty("rotation", face.turn());
			side.addProperty("texture", "#" + face.picture());
			if (isTinted) side.addProperty("tintindex", 0);
			faces.add(face.side(), side);
		}
		element.add("faces", faces);
		return element;
	}

	private static JsonArray numbers(Vector3f numbers) {
		JsonArray array = new JsonArray();
		// The game refuses the whole model when something is only a little bit outside.
		for (int i = 0; i < 3; i++) array.add(Math.clamp(rounded(numbers.get(i)), MIDDLE - LONGEST, MIDDLE + LONGEST));
		return array;
	}

	private static double rounded(double number) {
		// There's also a -0, and it looks strange.
		return Math.round(number * 10_000) / 10_000.0 + 0.0;
	}

	/** How it's turned around x first, then y and then z. */
	static double[] degrees(Quaternionf turn) {
		double x = turn.x;
		double y = turn.y;
		double z = turn.z;
		double w = turn.w;
		double sine = 2 * (w * y - x * z);
		if (Math.abs(sine) > STRAIGHT) {
			// Then x and z turn around the same line, so one of them is enough.
			return new double[] {0, Math.copySign(90, sine), rounded(Math.toDegrees(Math.atan2(2 * (w * z - x * y), 1 - 2 * (x * x + z * z))))};
		}
		return new double[] {rounded(Math.toDegrees(Math.atan2(2 * (w * x + y * z), 1 - 2 * (x * x + y * y)))), rounded(Math.toDegrees(Math.asin(sine))),
				rounded(Math.toDegrees(Math.atan2(2 * (w * z + x * y), 1 - 2 * (y * y + z * z))))};
	}
}
