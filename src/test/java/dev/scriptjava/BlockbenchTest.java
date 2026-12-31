package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.scriptjava.Blockbench.Project;
import dev.scriptjava.Blueprint.Bone;
import dev.scriptjava.Blueprint.Cube;
import dev.scriptjava.Blueprint.End;
import dev.scriptjava.Blueprint.Face;
import dev.scriptjava.Blueprint.Movement;
import dev.scriptjava.Blueprint.Track;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import org.bukkit.NamespacedKey;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

/** Reading the projects of Blockbench. */
class BlockbenchTest {
	private static Project read(FakeProject project) {
		return Blockbench.read(PackFile.of("golem.bbmodel", project.bytes()), _ -> null);
	}

	private static Blueprint blueprint(FakeProject project) {
		return read(project).blueprint();
	}

	private static String error(FakeProject project) {
		return assertThrows(IllegalArgumentException.class, () -> read(project)).getMessage();
	}

	private static FakeProject free() {
		return new FakeProject("free").picture(16, 16);
	}

	private static String numbers(float... numbers) {
		StringBuilder text = new StringBuilder();
		for (float number : numbers) text.append(String.format(Locale.ROOT, "%.2f", number).replaceAll("\\.?0+$", "").replaceAll("^-0$", "0")).append(' ');
		return text.toString().trim();
	}

	private static String numbers(Vector3f numbers) {
		return numbers(numbers.x, numbers.y, numbers.z);
	}

	/** Its middle, its size, and what's to its front when it's turned. */
	private static String text(Cube cube) {
		return numbers(cube.middle().at()) + " / " + numbers(cube.size()) + " / " + numbers(cube.middle().turn().transform(new Vector3f(0, 0, -1)));
	}

	private static String names(Blueprint blueprint) {
		return blueprint.bones().stream().map(Bone::name).collect(Collectors.joining(","));
	}

	@Test
	void cubesAreSeenFromTheMiddleOfTheBottom() {
		assertEquals("0 8 0 / 16 16 16 / 0 0 -1", text(blueprint(free().cube("a", "-8, 0, -8", "8, 16, 8").tree("a")).bones().getFirst().cubes().getFirst()));
		// Blocks of Minecraft have their middle somewhere else.
		assertEquals("0 8 0 / 16 16 16 / 0 0 -1", text(blueprint(new FakeProject("java_block").picture(16, 16).cube("a", "0, 0, 0", "16, 16, 16").tree("a"))
				.bones().getFirst().cubes().getFirst()));
	}

	@Test
	void cubesCanBeTurnedAroundAnyPoint() {
		Cube cube = blueprint(free().cube("a", "4, 0, -1", "8, 2, 1", "rotation: [0, 90, 0], origin: [0, 0, 0]").tree("a")).bones().getFirst().cubes().getFirst();
		// To the left, a quarter turn moves what's in the east to the north.
		assertEquals("0 1 -6 / 4 2 2 / -1 0 0", text(cube));
	}

	@Test
	void cubesCanBeBiggerThanTheirCorners() {
		assertEquals("0 8 0 / 17 17 17 / 0 0 -1", text(blueprint(free().cube("a", "-8, 0, -8", "8, 16, 8", "inflate: 0.5").tree("a")).bones().getFirst().cubes().getFirst()));
		assertEquals("0 8 0 / 32 16 9 / 0 0 -1", text(blueprint(free().cube("a", "-8, 0, -8", "8, 16, 8", "inflate: 0.5, stretch: [1.9375, 0.9375, 0.5]").tree("a"))
				.bones().getFirst().cubes().getFirst()));
		// Turned by 45 degrees, it gets so big that it still fills the block.
		assertEquals("0 8 0 / 22.63 16 22.63 / -0.71 0 -0.71", text(blueprint(free().cube("a", "-8, 0, -8", "8, 16, 8", "rescale: true, rotation: [0, 45, 0]").tree("a"))
				.bones().getFirst().cubes().getFirst()));
	}

	@Test
	void onlyWhatMovesIsABone() {
		Blueprint blueprint = blueprint(free().cube("a", "0, 0, 0", "2, 2, 2").cube("b", "0, 4, 0", "2, 6, 2")
				.group("still", "0, 4, 0", "rotation: [0, 180, 0]").group("arm", "0, 6, 0", "rotation: [10, 0, 0]")
				.tree("{uuid: still, children: [a, {uuid: arm, children: [b]}]}").animation("wave", "once", 1, FakeProject.turning("arm", 1, 0, 90)));
		assertEquals(",arm", names(blueprint));
		assertEquals("-1 1 -1 / 2 2 2 / 0 0 1", text(blueprint.bones().getFirst().cubes().getFirst()));
		Bone arm = blueprint.bones().get(1);
		assertEquals(0, arm.parent());
		assertEquals("0 4 0", numbers(arm.start().at()));
		assertEquals("0 2 0", numbers(arm.place()));
		assertEquals("10 0 0", numbers(arm.turn()));
		assertEquals("1 -1 1 / 2 2 2 / 0 0 -1", text(arm.cubes().getFirst()));
		assertEquals("script.java:bone/golem/1", arm.look().toString());
		// Together it's where it is in Blockbench.
		assertEquals("0 6 0", numbers(arm.rest().at()));
		assertEquals("0 0.17 0.98", numbers(arm.rest().turn().transform(new Vector3f(0, 0, -1))));
	}

	@Test
	void aHeadIsABone() {
		FakeProject project = free().cube("a", "0, 0, 0", "2, 2, 2").cube("b", "0, 0, 0", "2, 2, 2");
		for (String name : List.of("Head", "h_top", "hi_top")) {
			project.json.remove("groups");
			project.json.add("groups", new com.google.gson.JsonArray());
			Blueprint blueprint = blueprint(project.group("body", "0, 0, 0").group(name, "0, 0, 0").tree("{uuid: body, children: [a, {uuid: " + name + ", children: [b]}]}"));
			assertEquals("," + name, names(blueprint));
			assertTrue(blueprint.bones().get(1).isHead());
			assertTrue(blueprint.hasHead());
		}
		Blueprint twice = blueprint(free().cube("a", "0, 0, 0", "2, 2, 2").group("head", "0, 0, 0").group("h_nose", "0, 0, 0")
				.tree("{uuid: head, children: [{uuid: h_nose, children: [a]}]}"));
		assertEquals(",head", names(twice));
		assertFalse(blueprint(free().cube("a", "0, 0, 0", "2, 2, 2").tree("a")).hasHead());
	}

	@Test
	void oldProjectsWorkToo() {
		// The groups are in the tree itself, and two directions of animations are the other way around.
		FakeProject old = new FakeProject("bedrock", "4.10").picture(16, 16).cube("a", "0, 0, 0", "2, 2, 2")
				.tree("{name: arm, uuid: arm, origin: [0, 4, 0], rotation: [0, 0, 30], children: [a]}")
				.animation("wave", "true", 1, "arm: {name: arm, keyframes: [{channel: rotation, time: 0, data_points: [{x: 10, y: '20', z: 30}]},"
						+ " {channel: position, time: 0, data_points: [{x: 1, y: 2, z: 3}]}]}");
		old.json.remove("groups");
		Blueprint blueprint = blueprint(old);
		assertEquals(",arm", names(blueprint));
		assertEquals("0 0 30", numbers(blueprint.bones().get(1).turn()));
		Movement wave = blueprint.movement("wave");
		assertEquals(End.AGAIN, wave.end());
		assertEquals("-10 -20 30", numbers(wave.tracks().get(1).turn().at(0)));
		assertEquals("-1 2 3", numbers(wave.tracks().get(1).move().at(0)));
		assertNull(wave.tracks().get(1).size());

		FakeProject older = new FakeProject("free", "3.0").picture(16, 16).cube("a", "0, 0, 0", "2, 2, 2").tree("{name: head, uuid: g, origin: [0, 4, 0], rotation: [0, 0, 30], children: [a]}");
		older.json.add("cubes", older.json.remove("elements"));
		assertEquals("0 0 -30", numbers(blueprint(older).bones().get(1).turn()));
	}

	@Test
	void animationsHaveAnEnd() {
		Blueprint blueprint = blueprint(free().cube("a", "0, 0, 0", "2, 2, 2").group("arm", "0, 0, 0").tree("{uuid: arm, children: [a]}")
				.animation("Wave", "once", 1.5, FakeProject.turning("arm", 1, 0, 90))
				.animation("animation.golem.walk", "loop", 1, FakeProject.moving("arm", "position", 1, 0, 4))
				.animation("fall", "hold", 0, FakeProject.moving("arm", "scale", 2, 1, 2)));
		Movement wave = blueprint.movement("wave");
		assertEquals(End.NORMAL, wave.end());
		assertEquals(1.5, wave.seconds());
		assertFalse(wave.isOver(29));
		assertTrue(wave.isOver(30));
		assertEquals("45 0 0", numbers(wave.tracks().get(1).turn().at(wave.at(10))));
		// Other programs want long names. The last part is enough here.
		Movement walk = blueprint.movement("walk");
		assertSame(walk, blueprint.movement("animation.golem.walk"));
		assertFalse(walk.isOver(1000));
		assertEquals("1 0 0", numbers(walk.tracks().get(1).move().at(walk.at(25))));
		Movement fall = blueprint.movement("fall");
		assertEquals(End.STAY, fall.end());
		assertEquals(2, fall.seconds());
		assertEquals("2 0 0", numbers(fall.tracks().get(1).size().at(fall.at(1000))));
		assertEquals("golem.bbmodel has no animation \"jump\". It has animation.golem.walk, fall, Wave.",
				assertThrows(IllegalArgumentException.class, () -> blueprint.movement("jump")).getMessage());
		assertNull(blueprint.find("jump"));
		assertEquals("golem.bbmodel has no animation \"jump\". It has none at all.",
				assertThrows(IllegalArgumentException.class, () -> blueprint(free().cube("a", "0, 0, 0", "2, 2, 2")).movement("jump")).getMessage());
	}

	@Test
	void keyframesCanHaveTwoValuesAndCurves() {
		Movement wave = blueprint(free().cube("a", "0, 0, 0", "2, 2, 2").group("arm", "0, 0, 0").tree("{uuid: arm, children: [a]}")
				.animation("wave", "once", 2, "arm: {keyframes: [{channel: rotation, time: 0, interpolation: step, data_points: [{x: 1, y: 0, z: 0}, {x: 2, y: 0, z: 0}]},"
						+ " {channel: rotation, time: 1, interpolation: bezier, data_points: [{x: 0, y: '', z: 0}], bezier_right_time: [0.5, 0.1, 0.1], bezier_right_value: [0, 0, 0]},"
						+ " {channel: rotation, time: 2, interpolation: linear, data_points: [{x: 10, y: 0, z: 0}]}]}")).movement("wave");
		Keyframes turn = wave.tracks().get(1).turn();
		assertEquals("1 0 0", numbers(turn.at(0)));
		assertEquals("2 0 0", numbers(turn.at(0.5)));
		assertEquals("0 0 0", numbers(turn.at(1)));
		assertTrue(turn.at(1.25).x < 1);
	}

	@Test
	void whatDoesNothingIsNoBone() {
		Blueprint blueprint = blueprint(free().cube("a", "0, 0, 0", "2, 2, 2").group("arm", "0, 0, 0").tree("{uuid: arm, children: [a]}")
				.animation("idle", "loop", 1, FakeProject.turning("arm", 1, 0, 0)));
		assertEquals("", names(blueprint));
		assertTrue(blueprint.movement("idle").tracks().isEmpty());
	}

	@Test
	void facesHaveTheirPartOfThePicture() {
		FakeProject project = new FakeProject("bedrock").picture(64, 32).cube("a", "0, 0, 0", "2, 2, 0",
				"faces: {north: {uv: [32, 8, 64, 16], texture: 0, rotation: 90}, south: {uv: [0, 0, 80, 8]}, up: {uv: [0, 0, 1, 1], texture: 0}, east: {uv: [0, 0, 1, 1], texture: null}}").tree("a");
		project.json.getAsJsonObject("resolution").addProperty("width", 64);
		project.json.getAsJsonObject("resolution").addProperty("height", 32);
		List<Face> faces = blueprint(project).bones().getFirst().cubes().getFirst().faces();
		// It's flat, so nobody can see the others.
		assertEquals("north,south", faces.stream().map(Face::side).collect(Collectors.joining(",")));
		assertEquals("8 4 16 8", numbers(faces.getFirst().corners()));
		assertEquals(90, faces.getFirst().turn());
		assertEquals("0 0 16 4", numbers(faces.get(1).corners()));
		assertEquals(0, faces.get(1).picture());
	}

	@Test
	void someShineInTheDark() {
		Blueprint blueprint = blueprint(free().picture(16, 16, "name: 'eyes.png', render_mode: emissive")
				.cube("a", "0, 0, 0", "2, 2, 2", "faces: {north: {uv: [0, 0, 1, 1], texture: 1}, south: {uv: [0, 0, 1, 1], texture: 0}}")
				.cube("b", "0, 0, 0", "2, 2, 2", "light_emission: 7, shade: false").tree("a, b"));
		List<Cube> cubes = blueprint.bones().getFirst().cubes();
		assertEquals("0 null south, 15 up north, 7 up north south west east up down", cubes.stream()
				.map(cube -> cube.light() + " " + cube.shade() + " " + cube.faces().stream().map(Face::side).collect(Collectors.joining(" "))).collect(Collectors.joining(", ")));
	}

	@Test
	void picturesAreInTheProject() {
		Project project = read(free().picture(8, 8, "name: 'unused.png'").cube("a", "0, 0, 0", "2, 2, 2").tree("a"));
		assertEquals(List.of(0), List.copyOf(project.textures().keySet()));
		assertArrayEquals(FakeProject.png(16, 16), project.textures().get(0).png());
		assertNull(project.textures().get(0).animation());
		assertEquals(List.of(), project.problems());
		assertNull(project.display());
	}

	@Test
	void picturesCanBeNextToTheProject() {
		FakeProject project = free().cube("a", "0, 0, 0", "2, 2, 2").tree("a");
		project.json.getAsJsonArray("textures").get(0).getAsJsonObject().remove("source");
		PackFile skin = PackFile.of("mobs/skin.png", FakeProject.png(4, 4));
		Project read = Blockbench.read(PackFile.of("mobs/golem.bbmodel", project.bytes()), name -> name.equals("mobs/skin") ? skin : null);
		assertArrayEquals(skin.content(), read.textures().get(0).png());
		assertEquals("golem.bbmodel needs the picture skin.png, and that isn't there. Put it into the same folder.", error(project));
	}

	@Test
	void picturesCanMove() {
		Project project = read(free().picture(32, 96, "name: 'film.png', frame_time: 3, frame_interpolate: true, frame_order_type: back_and_forth")
				.cube("a", "0, 0, 0", "2, 2, 2", "faces: {north: {uv: [0, 0, 16, 16], texture: 1}}").tree("a"));
		assertEquals("{\"animation\":{\"frametime\":3,\"width\":32,\"height\":32,\"interpolate\":true,\"frames\":[0,1,2,1]}}", project.textures().get(1).animation());
		// In other formats it's only a high picture.
		FakeProject bedrock = new FakeProject("bedrock").picture(32, 96).cube("a", "0, 0, 0", "2, 2, 2").tree("a");
		assertNull(read(bedrock).textures().get(0).animation());
	}

	@Test
	void itKnowsItsSize() {
		FakeProject project = free().cube("a", "-8, 0, -4", "8, 30, 4", "rotation: [0, 90, 0]").cube("b", "-6, 0, -6", "6, 40, 6").group("hitbox", "0, 0, 0");
		Blueprint blueprint = blueprint(project.tree("a"));
		assertEquals("16 40", numbers(blueprint.width(), blueprint.height()));
		Blueprint boxed = blueprint(project.tree("a, {uuid: hitbox, children: [b]}"));
		assertEquals("12 40", numbers(boxed.width(), boxed.height()));
		assertEquals(1, boxed.bones().getFirst().cubes().size());
	}

	@Test
	void bigBonesAreSmallerInThePack() {
		Blueprint blueprint = blueprint(free().cube("a", "-8, 0, -8", "8, 48, 8").tree("a"));
		assertEquals(2, blueprint.bones().getFirst().scale());
		assertEquals(1, blueprint(free().cube("a", "-8, 0, -8", "8, 24, 8").tree("a")).bones().getFirst().scale());
	}

	@Test
	void hiddenThingsAreLeftOut() {
		Blueprint blueprint = blueprint(free().cube("a", "0, 0, 0", "2, 2, 2", "export: false").cube("b", "0, 0, 0", "2, 2, 2").cube("c", "0, 0, 0", "3, 3, 3")
				.group("old", "0, 0, 0", "export: false").tree("a, {uuid: old, children: [b]}"));
		// The last one isn't in the tree, but it's there.
		assertEquals("1.5 1.5 1.5 / 3 3 3 / 0 0 -1", blueprint.bones().getFirst().cubes().stream().map(BlockbenchTest::text).collect(Collectors.joining()));
	}

	@Test
	void animationsCanHaveFormulas() {
		FakeProject said = free().cube("a", "0, 0, 0", "2, 2, 2").group("arm", "0, 0, 0").tree("{uuid: arm, children: [a]}")
				.animation("idle", "loop", 0, "arm: {keyframes: [{channel: rotation, time: 0, data_points: [{x: 'math.sin(query.anim_time * 90) * speed', y: '20 / 2', z: 0}]},"
						+ " {channel: scale, time: 0, data_points: [{x: 'q.anim_time > 1', y: 1, z: 1}]}]}");
		said.json.addProperty("animation_variable_placeholders", "speed = 40\nslider = slider('turn', 1)\n\nnothing");
		Project project = read(said);
		assertEquals(List.of(), project.problems());
		Movement idle = project.blueprint().movement("idle");
		Track arm = idle.tracks().get(1);
		assertEquals("0 10 0", numbers(arm.turn().at(idle.at(0))));
		assertEquals("40 10 0", numbers(arm.turn().at(idle.at(20))));
		// It has no length, so it goes on and on.
		assertEquals("-40 10 0", numbers(arm.turn().at(idle.at(60))));
		assertEquals("40 10 0", numbers(arm.turn().at(idle.at(100))));
		assertEquals("1 1 1", numbers(arm.size().at(2)));
		assertTrue(arm.size().at(0).x > 0);
	}

	@Test
	void animationsCanHaveSounds() {
		FakeProject said = free().cube("a", "0, 0, 0", "2, 2, 2")
				.animation("stomp", "once", 1, FakeProject.sounds("0.5 stomp", "0.25 nothing", "0.5 entity.zombie.step"))
				.animation("roar", "once", 0, "effects: {type: effect, keyframes: [{channel: sound, time: 2, data_points: [{effect: '', file: 'C:\\\\Sounds\\\\roar.ogg'}]},"
						+ " {channel: sound, time: 1, data_points: [{effect: '', file: 'data:audio/ogg;base64,AAAA'}, {}]}]}");
		Project project = Blockbench.read(PackFile.of("golem.bbmodel", said.bytes()), _ -> null, name -> name.equals("nothing") ? null : NamespacedKey.minecraft(name.replaceAll(".*\\\\", "")));
		assertEquals(List.of("There's no sound \"nothing\" for the animation stomp of golem.bbmodel. It can be a file in the folder pack, like roar.ogg, or a"
				+ " sound of the game, like entity.iron_golem.attack."), project.problems());
		assertEquals("[0.5 minecraft:stomp, 0.5 minecraft:entity.zombie.step]", sounds(project.blueprint(), "stomp"));
		assertEquals("[2.0 minecraft:roar.ogg]", sounds(project.blueprint(), "roar"));
		assertEquals(2, project.blueprint().movement("roar").seconds());
	}

	private static String sounds(Blueprint blueprint, String animation) {
		return blueprint.movement(animation).sounds().stream().map(sound -> sound.seconds() + " " + sound.sound()).toList().toString();
	}

	@Test
	void whatTheGameCantShowIsSaid() {
		Project project = read(free().cube("a", "0, 0, 0", "2, 2, 2").element("name: tail, uuid: tail, type: mesh").element("name: point, uuid: point, type: locator")
				.group("arm", "0, 0, 0").tree("a, tail, point, {uuid: arm, children: []}")
				.animation("walk", "loop", 1, "arm: {keyframes: [{channel: rotation, time: 0, data_points: [{x: 'math.magic(3)', y: 0, z: 0}]}]}"));
		assertEquals(List.of("The animation walk of golem.bbmodel has a formula that only works in other programs, so it isn't there: math.magic(3)",
				"golem.bbmodel has something that's no cube (tail). The game can only show cubes, so it isn't there."), project.problems());
		assertNull(project.blueprint().find("walk"));

		FakeProject horse = free().cube("a", "0, 0, 0", "2, 2, 2");
		for (int i = 1; i <= 7; i++) horse.element("name: ear" + i + ", uuid: ear" + i + ", type: mesh");
		assertEquals(List.of("golem.bbmodel has 7 things that are no cubes (ear1, ear2, ear3, ear4, ear5 ...). The game can only show cubes, so they aren't there."),
				read(horse).problems());
	}

	@Test
	void whatIsBrokenIsExplained() {
		assertEquals("golem.bbmodel has no cubes.", error(free()));
		assertEquals("golem.bbmodel has no picture. Paint it in Blockbench first.", error(new FakeProject("free").cube("a", "0, 0, 0", "2, 2, 2")));
		for (String text : List.of("", "{", "[]", "{}", "{\"meta\": 3}", "hello")) {
			assertEquals("golem.bbmodel isn't a project of Blockbench, or it's broken.", assertThrows(IllegalArgumentException.class,
					() -> Blockbench.read(PackFile.of("golem.bbmodel", text.getBytes(StandardCharsets.UTF_8)), _ -> null)).getMessage());
		}
		assertEquals("golem.bbmodel is compressed, and only Blockbench can read that. Turn that off in its settings, and save the project again.",
				assertThrows(IllegalArgumentException.class, () -> Blockbench.read(PackFile.of("golem.bbmodel", "<lz>abc".getBytes(StandardCharsets.UTF_8)), _ -> null)).getMessage());
	}

	@Test
	void everyChangeIsAnotherVersion() {
		FakeProject project = free().cube("a", "0, 0, 0", "2, 2, 2");
		String version = blueprint(project).version();
		assertEquals(version, blueprint(project).version());
		assertFalse(version.equals(blueprint(project.cube("b", "0, 0, 0", "2, 2, 2")).version()));

		// Someone can also put the missing sound there later.
		PackFile file = PackFile.of("golem.bbmodel", project.animation("roar", "once", 1, FakeProject.sounds("0 roar")).bytes());
		assertFalse(Blockbench.read(file, _ -> null).blueprint().version().equals(Blockbench.read(file, _ -> null, NamespacedKey::minecraft).blueprint().version()));
	}

	@Test
	void theRobotHasAllItsBones() {
		Blueprint robot = blueprint(FakeProject.robot());
		assertEquals(",body,head,left_arm,right_arm", names(robot));
		assertEquals(Arrays.asList(-1, 0, 1, 1, 1), robot.bones().stream().map(Bone::parent).toList());
		assertEquals("20 32", numbers(robot.width(), robot.height()));
		assertEquals(5, robot.whole().size());
		assertEquals("8 18 0 / 4 12 4 / 0 0 -1", text(robot.whole().get(3)));
	}
}
