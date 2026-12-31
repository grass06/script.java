package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.scriptjava.Blueprint.Cube;
import dev.scriptjava.Blueprint.Face;
import dev.scriptjava.Blueprint.Frame;
import java.util.List;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

/** Writing cubes as a model for the game. */
class CubeModelTest {
	private static Cube cube(Vector3f middle, Vector3f turn, Vector3f size, int light, String shade) {
		return new Cube(new Frame(middle, Blueprint.turned(turn)), size, light, shade, List.of(new Face("north", new float[] {0, 0, 8, 16}, 90, 3)));
	}

	@Test
	void theGameCanReadIt() {
		assertEquals("{\"textures\":{\"3\":\"script.java:item/a/3\",\"particle\":\"script.java:item/a/3\"},\"elements\":[{\"from\":[4.0,7.0,7.0],\"to\":[12.0,9.0,9.0],"
				+ "\"faces\":{\"north\":{\"uv\":[0.0,0.0,8.0,16.0],\"rotation\":90,\"texture\":\"#3\"}}}]}",
				CubeModel.write(List.of(cube(new Vector3f(), new Vector3f(), new Vector3f(8, 2, 2), 0, null)), "script.java:item/a/", false).toString());
		assertEquals("{\"textures\":{\"3\":\"b/3\",\"particle\":\"b/3\"},\"elements\":[{\"from\":[5.0,7.0,7.0],\"to\":[13.0,9.0,9.0],"
				+ "\"rotation\":{\"origin\":[9.0,8.0,8.0],\"x\":0.0,\"y\":22.5,\"z\":0.0},\"light_emission\":15,\"shade_direction_override\":\"up\","
				+ "\"faces\":{\"north\":{\"uv\":[0.0,0.0,8.0,16.0],\"rotation\":90,\"texture\":\"#3\",\"tintindex\":0}}}]}",
				CubeModel.write(List.of(cube(new Vector3f(1, 0, 0), new Vector3f(0, 22.5f, 0), new Vector3f(8, 2, 2), 15, "up")), "b/", true).toString());
	}

	@Test
	void turnsAreTheSameAgain() {
		for (int x = -180; x <= 180; x += 45) {
			for (int y = -90; y <= 90; y += 15) {
				for (int z = -170; z <= 180; z += 50) {
					Quaternionf turn = Blueprint.turned(new Vector3f(x, y, z));
					double[] degrees = CubeModel.degrees(turn);
					Quaternionf again = Blueprint.turned(new Vector3f((float) degrees[0], (float) degrees[1], (float) degrees[2]));
					// The same turn can be written in two ways.
					assertEquals(1, Math.abs(turn.dot(again)), 1e-5, x + " " + y + " " + z);
				}
			}
		}
		assertArrayEquals(new double[] {0, 90, 0}, CubeModel.degrees(Blueprint.turned(new Vector3f(0, 90, 0))));
		assertArrayEquals(new double[] {-45, 0, 0}, CubeModel.degrees(Blueprint.turned(new Vector3f(-45, 0, 0))));
		assertArrayEquals(new double[] {10, 20, 30}, CubeModel.degrees(Blueprint.turned(new Vector3f(10, 20, 30))), 0.001);
	}

	@Test
	void cubesCanBeMadeToFit() {
		Cube big = cube(new Vector3f(0, 40, 0), new Vector3f(), new Vector3f(8, 16, 8), 0, null);
		assertEquals(2, CubeModel.scale(List.of(big)));
		assertEquals(1, CubeModel.scale(List.of(cube(new Vector3f(), new Vector3f(), new Vector3f(8, 16, 8), 0, null))));
		assertEquals(1, CubeModel.scale(List.of()));
		Cube placed = CubeModel.placed(List.of(big), 0.5f, new Vector3f(1, -20, 0)).getFirst();
		assertEquals(new Vector3f(1, 0, 0), placed.middle().at());
		assertEquals(new Vector3f(4, 8, 4), placed.size());
	}
}
