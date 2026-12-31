package dev.scriptjava;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import javax.imageio.ImageIO;

/** A project like Blockbench saves it. What's about something is JSON, and there it's fine to leave out the quotes. */
public final class FakeProject {
	final JsonObject json = new JsonObject();

	/** @param format what it's made for, like "free" or "java_block" */
	FakeProject(String format) {
		this(format, "5.0");
	}

	FakeProject(String format, String version) {
		json.add("meta", parse("{format_version: '" + version + "', model_format: '" + format + "', box_uv: false}"));
		json.add("resolution", parse("{width: 16, height: 16}"));
		for (String list : List.of("elements", "groups", "outliner", "textures", "animations")) json.add(list, new JsonArray());
	}

	private static JsonElement parse(String text) {
		return JsonParser.parseString(text);
	}

	private FakeProject add(String list, String text) {
		json.getAsJsonArray(list).add(parse(text));
		return this;
	}

	/** With the first picture on all sides. */
	FakeProject cube(String id, String from, String to) {
		return cube(id, from, to, "color: 1");
	}

	FakeProject cube(String id, String from, String to, String about) {
		StringBuilder faces = new StringBuilder();
		for (String side : List.of("north", "east", "south", "west", "up", "down")) faces.append(side).append(": {uv: [0, 0, 16, 16], texture: 0}, ");
		return element("name: " + id + ", uuid: " + id + ", type: cube, from: [" + from + "], to: [" + to + "], faces: {" + faces + "rest: 0}, " + about);
	}

	/** @param about what's said twice counts the second time */
	FakeProject element(String about) {
		return add("elements", "{" + about + "}");
	}

	FakeProject group(String id, String origin) {
		return group(id, origin, "color: 1");
	}

	FakeProject group(String id, String origin, String about) {
		return add("groups", "{name: " + id + ", uuid: " + id + ", origin: [" + origin + "], " + about + "}");
	}

	/** @param tree like "a, {uuid: b, children: [c]}" */
	FakeProject tree(String tree) {
		json.add("outliner", parse("[" + tree + "]"));
		return this;
	}

	FakeProject picture(int width, int height) {
		return picture(width, height, "name: 'skin.png'");
	}

	FakeProject picture(int width, int height, String about) {
		return add("textures", "{uv_width: 16, uv_height: 16, source: 'data:image/png;base64," + Base64.getEncoder().encodeToString(png(width, height)) + "', " + about + "}");
	}

	static byte[] png(int width, int height) {
		ByteArrayOutputStream png = new ByteArrayOutputStream();
		try {
			ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB), "png", png);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		return png.toByteArray();
	}

	/** @param moves what it does with each group, like "arm: {keyframes: [{channel: rotation, time: 0, data_points: [{x: 45, y: 0, z: 0}]}]}" */
	FakeProject animation(String name, String loop, double length, String moves) {
		return add("animations", "{name: '" + name + "', loop: " + loop + ", length: " + length + ", animators: {" + moves + "}}");
	}

	/** Turns a group around x: at the start, and at the end. */
	static String turning(String group, double seconds, double from, double to) {
		return moving(group, "rotation", seconds, from, to);
	}

	static String moving(String group, String channel, double seconds, double from, double to) {
		return group + ": {name: " + group + ", type: bone, keyframes: [" + key(channel, 0, from) + ", " + key(channel, seconds, to) + "]}";
	}

	/** @param all when and what, like "0.5 stomp" */
	static String sounds(String... all) {
		StringBuilder keyframes = new StringBuilder();
		for (String sound : all) {
			String[] said = sound.split(" ", 2);
			keyframes.append("{channel: sound, time: ").append(said[0]).append(", data_points: [{effect: '").append(said[1]).append("', locator: '', file: ''}]}, ");
		}
		return "effects: {name: Effects, type: effect, keyframes: [" + keyframes + "{channel: particle, time: 0, data_points: [{effect: flame}]}]}";
	}

	private static String key(String channel, double time, double x) {
		return "{channel: " + channel + ", time: " + time + ", interpolation: linear, data_points: [{x: '" + x + "', y: 0, z: 0}]}";
	}

	public byte[] bytes() {
		return json.toString().getBytes(StandardCharsets.UTF_8);
	}

	/** Something small without animations, which can also be a block. */
	public static FakeProject box() {
		return new FakeProject("free").picture(16, 16).cube("box", "-4, 0, -4", "4, 10, 4").tree("box");
	}

	/** A robot with a head, two arms and all usual animations. Its front is the north. */
	public static FakeProject robot() {
		return new FakeProject("free").picture(16, 16)
				.cube("legs", "-4, 0, -2", "4, 12, 2").cube("chest", "-6, 12, -3", "6, 24, 3").cube("face", "-4, 24, -4", "4, 32, 4")
				.cube("left", "6, 12, -2", "10, 24, 2").cube("right", "-10, 12, -2", "-6, 24, 2")
				.group("body", "0, 12, 0").group("head", "0, 24, 0").group("left_arm", "6, 22, 0").group("right_arm", "-6, 22, 0")
				.tree("legs, {uuid: body, children: [chest, {uuid: head, children: [face]}, {uuid: left_arm, children: [left]}, {uuid: right_arm, children: [right]}]}")
				.animation("idle", "loop", 2, turning("left_arm", 1, 0, 5))
				.animation("walk", "loop", 1, turning("left_arm", 0.5, -40, 40) + ", " + turning("right_arm", 0.5, 40, -40))
				.animation("attack", "once", 0.5, turning("right_arm", 0.25, 0, -90))
				.animation("wave", "once", 1, turning("left_arm", 0.5, 0, 160))
				.animation("sleep", "hold", 1, turning("body", 1, 0, 90))
				.animation("death", "hold", 2, turning("body", 1, 0, -90));
	}
}
