package dev.scriptjava;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

/**
 * A file that scripts can use from the folder "pack".
 *
 * @param name how scripts call it, like "ranks/Admin.png"
 * @param key what it's called in the resource pack, like "ranks/admin". Minecraft only allows small letters there
 * @param width in pixels, and 0 when it's no picture
 * @param content how it goes into the resource pack
 */
record PackFile(String name, Kind kind, String key, int width, int height, byte[] content) {
	enum Kind {
		PICTURE,
		/** A 3D model for an item or a block, like Minecraft has them. */
		MODEL,
		/** A 3D model like Blockbench saves it. It can have bones and animations. */
		PROJECT,
		SOUND
	}

	private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
	/** What files of each kind start with, and a dot is any byte. */
	private static final Map<String, Pattern> STARTS = Map.of(
			"png", start("\u0089PNG"),
			"jpg", start("\u00FF\u00D8\u00FF"),
			"gif", start("GIF8"),
			"bmp", start("BM....\0\0"),
			"webp", start("RIFF....WEBP"),
			"ogg", start("OggS"),
			"wav", start("RIFF....WAVE"),
			"mp3", start("ID3|\u00FF[\u00F2\u00F3\u00FA\u00FB]"));
	private static final int LONGEST_START = 12;
	/** Where a PNG file says how big it is. */
	private static final int PNG_WIDTH = 16;
	private static final int PNG_HEIGHT = 20;
	/** Minecraft makes smaller ones of them for blocks far away, again and again half as big. Only these sizes are good for that, and what's twice as big. */
	private static final int SMALLEST_ON_BLOCK = 16;
	private static final int LARGEST_ON_BLOCK = 512;

	/** @throws IllegalArgumentException when Minecraft can't use it, with the reason */
	static PackFile of(String name, byte[] content) {
		int dot = name.lastIndexOf('.');
		String ending = name.substring(dot + 1).toLowerCase(Locale.ROOT);
		String key = (dot < 0 ? name : name.substring(0, dot)).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9/._-]", "_");
		return switch (ending) {
			case "png", "jpg", "jpeg", "gif", "bmp" -> picture(name, key, content);
			case "ogg" -> {
				if (!startsWith(content, "OggS".getBytes())) throw new IllegalArgumentException(name + " isn't a real OGG file.");
				yield new PackFile(name, Kind.SOUND, key, 0, 0, content);
			}
			case "json" -> new PackFile(name, Kind.MODEL, key, 0, 0, content);
			case "bbmodel" -> {
				Blockbench.json(name, content);
				yield new PackFile(name, Kind.PROJECT, key, 0, 0, content);
			}
			case "mp3", "wav", "flac", "m4a" -> throw new IllegalArgumentException(name + " isn't an OGG file, and Minecraft only plays those.");
			default -> throw new IllegalArgumentException(name + " isn't something that Minecraft can use."
					+ " It takes pictures (PNG), sounds (OGG) and 3D models from Blockbench (BBMODEL or JSON).");
		};
	}

	private static Pattern start(String bytes) {
		return Pattern.compile(bytes, Pattern.DOTALL);
	}

	/** The ending that a picture or a sound should have, like "png". Null when it's something else. */
	static String ending(byte[] content) {
		String start = new String(content, 0, Math.min(content.length, LONGEST_START), StandardCharsets.ISO_8859_1);
		return STARTS.entrySet().stream().filter(kind -> kind.getValue().matcher(start).lookingAt()).map(Map.Entry::getKey).findFirst().orElse(null);
	}

	private static PackFile picture(String name, String key, byte[] content) {
		byte[] png = startsWith(content, PNG) ? content : png(name, read(name, content));
		if (png.length < PNG_HEIGHT + 4) throw unreadable(name);
		return new PackFile(name, Kind.PICTURE, key, number(png, PNG_WIDTH), number(png, PNG_HEIGHT), png);
	}

	private static byte[] png(String name, BufferedImage image) {
		ByteArrayOutputStream written = new ByteArrayOutputStream();
		try {
			ImageIO.write(image, "png", written);
		} catch (IOException e) {
			throw unreadable(name);
		}
		return written.toByteArray();
	}

	/** Its pixels. */
	BufferedImage image() {
		return read(name, content);
	}

	private static BufferedImage read(String name, byte[] content) {
		try {
			BufferedImage image = ImageIO.read(new MemoryCacheImageInputStream(new ByteArrayInputStream(content)));
			if (image != null) return image;
		} catch (IOException | RuntimeException e) {
			// The message is the same.
		}
		throw unreadable(name);
	}

	private static IllegalArgumentException unreadable(String name) {
		return new IllegalArgumentException(name + " isn't a picture that Java can read. Save it as a PNG file.");
	}

	private static boolean startsWith(byte[] content, byte[] start) {
		return content.length >= start.length && Arrays.equals(content, 0, start.length, start, 0, start.length);
	}

	private static int number(byte[] content, int at) {
		return (content[at] & 0xFF) << 24 | (content[at + 1] & 0xFF) << 16 | (content[at + 2] & 0xFF) << 8 | content[at + 3] & 0xFF;
	}

	/** Whether it can be in a text. The game keeps those on sheets of this size. */
	boolean fitsInText() {
		return kind == Kind.PICTURE && width <= PackWriter.LARGEST_ICON && height <= PackWriter.LARGEST_ICON;
	}

	/** Whether it's painted like Minecraft's own armor. */
	boolean isArmor() {
		return kind == Kind.PICTURE && width == 2 * height && width % 64 == 0;
	}

	/** Whether it has several pictures below each other. */
	boolean isFilm() {
		return kind == Kind.PICTURE && height > width && height % width == 0;
	}

	String size() {
		return width + " x " + height + " pixels";
	}

	/** The same picture in a size that's good for blocks. With one that isn't, all blocks of the game would look rough from far away. */
	byte[] forBlocks() {
		int size = Math.clamp(Integer.highestOneBit(2 * width - 1), SMALLEST_ON_BLOCK, LARGEST_ON_BLOCK);
		int allPictures = isFilm() ? height / width * size : size;
		if (width == size && height == allPictures) return content;
		BufferedImage good = new BufferedImage(size, allPictures, BufferedImage.TYPE_INT_ARGB);
		Graphics2D graphics = good.createGraphics();
		// When it gets bigger, its pixels stay sharp.
		if (width > size) graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		graphics.drawImage(image(), 0, 0, size, allPictures, null);
		graphics.dispose();
		return png(name, good);
	}
}
