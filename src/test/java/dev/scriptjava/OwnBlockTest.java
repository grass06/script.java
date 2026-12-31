package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.destroystokyo.paper.event.block.BlockDestroyEvent;
import dev.scriptjava.internal.ScriptClassLoader;
import io.papermc.paper.event.player.PlayerPickBlockEvent;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import org.bukkit.ExplosionResult;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Container;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.CraftingRecipe;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ShapelessRecipe;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Blocks that scripts made up. */
class OwnBlockTest extends RunningScriptTest {
	@TempDir
	Path folder;
	private final FakeWorld world = new FakeWorld("world");
	private final FakeSender steve = FakeSender.player("Steve");
	private final Player player = steve.player();
	private final Block place = world.block(1, 64, 1);
	private ScriptBlock ruby;

	@BeforeEach
	void setUpServer() throws IOException {
		for (String name : List.of("ruby", "top", "front")) {
			ImageIO.write(new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB), "png", folder.resolve(name + ".png").toFile());
		}
		Files.writeString(folder.resolve("tada.ogg"), "OggS ...");
		PackFolder.current = new PackFolder(folder, _ -> {});
		PackFolder.current.read();
		platform.online.add(player);
		steve.place = world.at(1.5, 64, 4.5);
	}

	@AfterEach
	void close() {
		runtime.close();
		PackFolder.current = null;
	}

	/** There's one in the world, and Steve holds another one. */
	private void startWithRuby() throws Throwable {
		start(script -> ruby = script.customBlock("ruby_ore", "ruby.png", "<red>Ruby ore"));
		ruby.place(place);
		steve.hand = ruby.item(2);
	}

	private static String error(Runnable code) {
		return assertThrows(RuntimeException.class, code::run).getMessage();
	}

	private ScriptRuntime another() {
		return runtime(new ScriptClassLoader(Map.of(), getClass().getClassLoader()));
	}

	@Test
	void aScriptPutsItsBlocksIntoTheWorld() throws Throwable {
		startWithRuby();
		assertEquals(BlockKinds.FREE.getFirst(), place.getBlockData().getAsString());
		assertTrue(ruby.is(place));
		assertSame(ruby, Script.customBlock(place));
		assertSame(ruby, Script.customBlock("Ruby_Ore"));
		ruby.place(world.at(5.5, 70.2, 5.5));
		assertTrue(ruby.is(world.block(5, 70, 5)));
		Block mushroom = world.block(2, 64, 1);
		mushroom.setBlockData(FakeWorld.data("minecraft:red_mushroom_block[down=true,east=true,north=true,south=true,up=true,west=true]"));
		for (Block other : List.of(mushroom, world.block(0, 0, 0))) {
			assertFalse(ruby.is(other));
			assertNull(Script.customBlock(other));
		}
	}

	@Test
	void theItemKnowsWhatItIs() throws Throwable {
		startWithRuby();
		FakeItem item = (FakeItem) ruby.item();
		assertEquals("script.java:block/ruby_ore", item.look.toString());
		assertEquals("TRIAL_KEY <red>Ruby ore", item.name);
		assertEquals(64, ruby.item(64).getAmount());
		assertEquals(1, ruby.item().getAmount());
		assertTrue(ruby.is(item));
		assertFalse(ruby.is(new FakeItem("stick")));
		assertFalse(ruby.is((ItemStack) null));
		start(another(), script -> {
			assertEquals("TRIAL_KEY Moon rock 2", ((FakeItem) script.customBlock("moon_rock-2", "minecraft:stone").item()).name);
			assertEquals("TRIAL_KEY Moon <gray>From far away", ((FakeItem) script.customBlock("moon", "ruby.png", "Moon", "<gray>From far away").item()).name);
		});
	}

	@Test
	void areasCanBeFilledWithThem() throws Throwable {
		TestScript script = start(_ -> {});
		ruby = script.customBlock("ruby_ore", "ruby.png");
		Area area = script.area(world.at(5, 60, 5), world.at(6, 61, 7));
		area.fill(ruby);
		assertEquals(12, area.blocks().size());
		for (Block block : area.blocks()) assertTrue(ruby.is(block), block.toString());
	}

	@Test
	void theGroundOfAWorldCanBeMadeOfThem() throws Throwable {
		start(script -> {
			ScriptBlock dust = script.customBlock("dust", "ruby.png");
			ScriptBlock rock = script.customBlock("rock", "ruby.png").front("front.png");
			Terrain moon = script.terrain().ground(dust, rock, Material.STONE)
					.height((x, _) -> x < 5 ? 64 : 80).cliffs(rock)
					.top((x, _, _) -> x == 1 ? rock : x == 2 ? Material.SAND : null);
			TerrainGenerator generator = moon.generator();
			assertEquals("64 " + dust.data() + ", 63 to 61 " + rock.data() + ", 60 to -63 STONE, -64 BEDROCK", ground(generator, 0));
			assertEquals("64 to 61 " + rock.data() + ", 60 to -63 STONE, -64 BEDROCK", ground(generator, 1));
			assertEquals("64 SAND, 63 to 61 " + rock.data() + ", 60 to -63 STONE, -64 BEDROCK", ground(generator, 2));
			assertEquals("80 to 77 " + rock.data() + ", 76 to -63 STONE, -64 BEDROCK", ground(generator, 5));
			assertEquals("80 " + dust.data() + ", 79 to 77 " + rock.data() + ", 76 to -63 STONE, -64 BEDROCK", ground(generator, 6));
			assertEquals("80 to -63 " + rock.data() + ", -64 BEDROCK", ground(script.terrain().height(80).ground(rock).generator(), 0));
		});
	}

	private static String ground(TerrainGenerator generator, int x) {
		return TerrainTest.describe(TerrainTest.column(generator, x, 0));
	}

	@Test
	void theyAreTheSameOnesAfterARestart() throws Throwable {
		List<String> packs = new ArrayList<>();
		platform.blocks().whenNew(() -> packs.add("new"));
		start(script -> {
			script.customBlock("moon", "ruby.png");
			script.customBlock("mars", "ruby.png").top("top.png").front("front.png");
		});
		platform.tick(3);
		// Once for both of them.
		assertEquals(List.of("new"), packs);
		runtime.close();

		platform.restartBlocks();
		platform.blocks().whenNew(() -> packs.add("new again"));
		start(another(), script -> {
			ScriptBlock venus = script.customBlock("venus", "ruby.png");
			ScriptBlock mars = script.customBlock("mars", "ruby.png").top("top.png").front("front.png");
			script.customBlock("moon", "ruby.png");
			mars.place(place);
			assertEquals(BlockKinds.FREE.get(1), place.getBlockData().getAsString());
			assertEquals(BlockKinds.FREE.get(2), mars.data(BlockFace.EAST).getAsString());
			assertEquals(BlockKinds.FREE.get(4), mars.data(BlockFace.WEST).getAsString());
			assertEquals(BlockKinds.FREE.get(5), venus.data(BlockFace.WEST).getAsString());
			assertEquals("The front can only look to the NORTH, EAST, SOUTH or WEST, not UP.", error(() -> mars.data(BlockFace.UP)));
		});
		platform.tick(3);
		assertEquals(List.of("new", "new again"), packs);
	}

	@Test
	void itCanComeAfterLoad() throws Throwable {
		TestScript script = start(_ -> {});
		script.customBlock("moon", "ruby.png").front("front.png");
		assertTrue(platform.blocks().known().isEmpty());
		platform.tick(1);
		assertEquals(4, platform.blocks().known().iterator().next().kinds().size());
		// When it's needed at once, it doesn't wait.
		assertEquals(BlockKinds.FREE.get(4), script.customBlock("mars", "ruby.png").data().getAsString());
	}

	@Test
	void mushroomBlocksDontChangeAnyMore() throws Throwable {
		start(script -> script.customItem("x", new FakeItem("x")));
		platform.tick(100);
		assertEquals(0, platform.blocks.kept);
		runtime.close();
		start(another(), script -> script.customBlock("moon", "ruby.png"));
		assertEquals(1, platform.blocks.kept);
		// Someone can reload the settings of the server.
		platform.tick(20);
		assertEquals(2, platform.blocks.kept);
		// There are some in the world already when the server starts.
		platform.restartBlocks();
		assertEquals(3, platform.blocks.kept);
	}

	@Test
	void anotherServerNeedsHelp() throws Throwable {
		platform.blocks.isTooDifferent = true;
		start(script -> script.customBlock("moon", "ruby.png"));
		platform.tick(100);
		assertEquals(1, platform.logged().size());
		assertTrue(platform.logged().getFirst().contains("set disable-mushroom-block-updates to true in config/paper-global.yml"), platform.logged().toString());
	}

	private PlayerInteractEvent click(Action action, Block block, EquipmentSlot hand) {
		PlayerInteractEvent event = new PlayerInteractEvent(player, action, hand == EquipmentSlot.HAND ? steve.hand : steve.otherHand, block, BlockFace.UP, hand);
		platform.fire(event);
		return event;
	}

	private PlayerInteractEvent rightClick(Block block) {
		return click(Action.RIGHT_CLICK_BLOCK, block, EquipmentSlot.HAND);
	}

	@Test
	void playersPlaceThem() throws Throwable {
		startWithRuby();
		ruby.onPlace((who, block) -> heard.add(who.getName() + " placed " + block + " " + ruby.is(block)));
		Block ground = world.block(5, 63, 5);
		ground.setType(Material.STONE);
		assertSame(Event.Result.DENY, rightClick(ground).useItemInHand());
		assertTrue(ruby.is(world.block(5, 64, 5)));
		assertEquals(1, steve.hand.getAmount());
		assertEquals(List.of("Steve placed 5 64 5 true"), heard);
		assertEquals(List.of("new OAK_PLANKS at 5 64 5"), platform.blocks.sounds);
		assertEquals(List.of("swings HAND"), steve.shown);
		// Grass goes away.
		ground.setType(Material.SHORT_GRASS);
		steve.mode = GameMode.CREATIVE;
		rightClick(ground);
		assertTrue(ruby.is(ground));
		assertEquals(1, steve.hand.getAmount());
		platform.blocks.hasRoom = false;
		rightClick(place);
		assertFalse(ruby.is(world.block(1, 65, 1)));
		assertEquals(2, heard.size());
	}

	@Test
	void aBlockWithAFrontLooksAtThePlayer() throws Throwable {
		start(script -> ruby = script.customBlock("oven", "ruby.png").front("front.png"));
		steve.hand = ruby.item();
		List<String> kinds = new ArrayList<>();
		steve.mode = GameMode.CREATIVE;
		for (float yaw : new float[] {0, 90, 180, -90}) {
			steve.place.setYaw(yaw);
			place.setType(Material.SHORT_GRASS);
			rightClick(place);
			kinds.add(place.getBlockData().getAsString());
		}
		// To the north when the player looks to the south, and so on.
		assertEquals(BlockKinds.FREE.subList(0, 4), kinds);
	}

	@Test
	void otherThingsCanHappenInsteadOfPlacing() throws Throwable {
		startWithRuby();
		Block chest = world.block(5, 63, 5);
		Block above = world.block(5, 64, 5);
		chest.setType(Material.CHEST);
		platform.blocks.reacting.add(Material.CHEST);
		assertSame(Event.Result.ALLOW, rightClick(chest).useInteractedBlock());
		assertFalse(ruby.is(above));
		steve.sneaks = true;
		rightClick(chest);
		assertTrue(ruby.is(above));
		assertEquals(1, steve.hand.getAmount());

		above.setType(Material.AIR);
		ruby.onPlace((_, _, event) -> event.setCancelled(true));
		rightClick(chest);
		assertSame(Material.AIR, above.getType());
		ruby.onPlace((_, _) -> heard.add("placed"));
		runtime.listen(BlockPlaceEvent.class, EventPriority.NORMAL, event -> event.setCancelled(true));
		rightClick(chest);
		assertSame(Material.AIR, above.getType());
		runtime.listen(PlayerInteractEvent.class, EventPriority.NORMAL, event -> event.setCancelled(true));
		rightClick(chest);
		assertEquals(1, steve.hand.getAmount());
		assertEquals(List.of(), heard);
	}

	@Test
	void oneClickUsesOneHand() throws Throwable {
		startWithRuby();
		steve.hand = ruby.item();
		steve.otherHand = ruby.item();
		Block ground = world.block(5, 63, 5);
		ground.setType(Material.STONE);
		rightClick(ground);
		// That was the last one, but the game of the player still tries the other hand.
		steve.hand = null;
		assertSame(Event.Result.DENY, click(Action.RIGHT_CLICK_BLOCK, world.block(5, 64, 5), EquipmentSlot.OFF_HAND).useItemInHand());
		assertFalse(ruby.is(world.block(5, 65, 5)));
		platform.tick(4);
		click(Action.RIGHT_CLICK_BLOCK, world.block(5, 64, 5), EquipmentSlot.OFF_HAND);
		assertTrue(ruby.is(world.block(5, 65, 5)));
		assertEquals("swings OFF_HAND", steve.shown.getLast());
	}

	/** The server looks what's in front of the player when their game says that the item was used. By then that's the new block. */
	private PlayerInteractEvent useItem(Block inFront) {
		PlayerInteractEvent event = new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, steve.hand, inFront, BlockFace.UP, EquipmentSlot.HAND);
		event.setUseInteractedBlock(Event.Result.DENY);
		platform.fire(event);
		return event;
	}

	@Test
	void oneClickPlacesOneBlock() throws Throwable {
		startWithRuby();
		Block ground = world.block(5, 63, 5);
		ground.setType(Material.STONE);
		rightClick(ground);
		useItem(world.block(5, 64, 5));
		assertFalse(ruby.is(world.block(5, 65, 5)));
		assertEquals(1, steve.hand.getAmount());
		ruby.onClick((_, block) -> {
			heard.add("clicked " + block);
			block.setType(Material.AIR);
		});
		Block behind = world.block(1, 64, 0);
		ruby.place(behind);
		rightClick(place);
		useItem(behind);
		assertEquals(List.of("clicked 1 64 1"), heard);
	}

	@Test
	void clicksRunCode() throws Throwable {
		startWithRuby();
		assertSame(Event.Result.ALLOW, click(Action.LEFT_CLICK_BLOCK, place, EquipmentSlot.HAND).useInteractedBlock());
		ruby.onClick(who -> heard.add(who.getName()));
		assertSame(Event.Result.DENY, rightClick(place).useItemInHand());
		assertSame(Event.Result.DENY, click(Action.RIGHT_CLICK_BLOCK, place, EquipmentSlot.OFF_HAND).useItemInHand());
		platform.tick(4);
		ruby.onClick((who, block) -> heard.add(who.getName() + " " + block));
		rightClick(place);
		ruby.onClick((_, block, event) -> heard.add(event.getAction() + " " + block));
		rightClick(place);
		assertEquals(List.of("Steve", "Steve 1 64 1", "RIGHT_CLICK_BLOCK 1 64 1"), heard);
		assertEquals(2, steve.hand.getAmount());

		// Who sneaks can still build something there.
		steve.sneaks = true;
		rightClick(place);
		assertTrue(ruby.is(world.block(1, 65, 1)));
		assertEquals(3, heard.size());
		steve.hand = null;
		rightClick(place);
		assertEquals(4, heard.size());
		runtime.listen(PlayerInteractEvent.class, EventPriority.NORMAL, event -> event.setUseInteractedBlock(Event.Result.DENY));
		rightClick(place);
		assertEquals(4, heard.size());
	}

	@Test
	void itTakesAsLongAsForTheOtherBlock() throws Throwable {
		startWithRuby();
		platform.blocks.breakSpeeds.putAll(Map.of(Material.OAK_PLANKS, 0.5, Material.OBSIDIAN, 0.1, Material.BEDROCK, 0.0, Material.RED_MUSHROOM_BLOCK, 2.0));
		steve.lookingAt = place;
		platform.tick(1);
		assertEquals(0.25, platform.blocks.speeds.get(player));
		ruby.like(Material.OBSIDIAN);
		platform.tick(1);
		assertEquals(0.05, platform.blocks.speeds.get(player));
		ruby.like(Material.BEDROCK);
		platform.tick(1);
		assertEquals(0, platform.blocks.speeds.get(player));
		steve.mode = GameMode.CREATIVE;
		platform.tick(1);
		assertEquals(1, platform.blocks.speeds.get(player));
		steve.mode = GameMode.SURVIVAL;
		for (Block other : new Block[] {world.block(0, 0, 0), null}) {
			steve.lookingAt = place;
			platform.tick(1);
			steve.lookingAt = other;
			platform.tick(1);
			assertEquals(1, platform.blocks.speeds.get(player));
		}
		// When they turn around and click at once, the server didn't see it yet.
		ruby.like(Material.OBSIDIAN);
		click(Action.LEFT_CLICK_BLOCK, place, EquipmentSlot.HAND);
		assertEquals(0.05, platform.blocks.speeds.get(player));
	}

	private BlockBreakEvent breakBlock(Block block) {
		return platform.blocks.breakIt(player, block);
	}

	private List<String> dropped() {
		List<String> dropped = List.copyOf(platform.blocks.dropped);
		platform.blocks.dropped.clear();
		return dropped;
	}

	@Test
	void theBlockItselfFallsOut() throws Throwable {
		startWithRuby();
		assertEquals(0, breakBlock(place).getExpToDrop());
		assertEquals(List.of("TRIAL_KEY <red>Ruby ore at 1 64 1"), dropped());
		assertEquals(List.of("broken OAK_PLANKS at 1 64 1"), platform.blocks.sounds);
		steve.mode = GameMode.CREATIVE;
		breakBlock(place);
		assertEquals(List.of(), dropped());
		steve.mode = GameMode.SURVIVAL;
		Block stone = world.block(9, 9, 9);
		stone.setType(Material.STONE);
		breakBlock(stone);
		assertEquals(List.of(), dropped());
		assertEquals(2, platform.blocks.sounds.size());
	}

	/** Some plugins only ask whether someone could break it, with an event of their own. */
	@Test
	void nothingFallsOutWhenNobodyBreaksIt() throws Throwable {
		startWithRuby();
		platform.fire(new BlockBreakEvent(place, player));
		assertEquals(List.of(), dropped());
		Block stone = world.block(9, 9, 9);
		stone.setType(Material.STONE);
		breakBlock(stone);
		assertEquals(List.of(), dropped());
	}

	@Test
	void otherThingsCanFallOut() throws Throwable {
		startWithRuby();
		ruby.drops(new FakeItem("gem"), new FakeItem("stone", 2)).xp(5).like(Material.DIAMOND_ORE);
		assertEquals(5, breakBlock(place).getExpToDrop());
		assertEquals(List.of("gem at 1 64 1", "2 stone at 1 64 1"), dropped());
		ruby.drops();
		breakBlock(place);
		platform.blocks.hasSilkTouch = true;
		breakBlock(place);
		assertEquals(List.of(), dropped());
		ruby.drops(new FakeItem("gem"));
		assertEquals(0, breakBlock(place).getExpToDrop());
		assertEquals(List.of("TRIAL_KEY <red>Ruby ore at 1 64 1"), dropped());
		platform.blocks.tooHard.add(Material.DIAMOND_ORE);
		platform.blocks.hasSilkTouch = false;
		assertEquals(0, breakBlock(place).getExpToDrop());
		assertEquals(List.of(), dropped());
	}

	@Test
	void luckGivesMoreOres() throws Throwable {
		startWithRuby();
		ruby.drops(new FakeItem("gem", 2)).xp(3, 5).like(Material.DIAMOND_ORE);
		platform.blocks.fortune = 3;
		Set<Integer> xp = new TreeSet<>();
		Set<String> dropped = new TreeSet<>();
		for (int i = 0; i < 500; i++) {
			xp.add(breakBlock(place).getExpToDrop());
			dropped.addAll(dropped());
		}
		assertEquals(Set.of(3, 4, 5), xp);
		assertEquals(Set.of("2 gem at 1 64 1", "4 gem at 1 64 1", "6 gem at 1 64 1", "8 gem at 1 64 1"), dropped);
		// It's only for ores.
		ruby.like(Material.STONE);
		for (int i = 0; i < 100; i++) breakBlock(place);
		assertEquals(Set.of("2 gem at 1 64 1"), Set.copyOf(dropped()));
	}

	@Test
	void breakingRunsCode() throws Throwable {
		startWithRuby();
		Block next = world.block(2, 64, 1);
		ruby.place(next);
		ruby.onBreak((who, block) -> {
			heard.add(who.getName() + " broke " + block);
			breakBlock(next);
		});
		breakBlock(place);
		assertEquals(List.of("Steve broke 1 64 1"), heard);
		assertEquals(2, dropped().size());
		ruby.onBreak((_, _, event) -> event.setDropItems(false));
		breakBlock(place);
		assertEquals(List.of(), dropped());
		ruby.onBreak((_, _, event) -> event.setCancelled(true));
		assertTrue(breakBlock(place).isCancelled());
		ruby.onBreak((_, _) -> Integer.parseInt("x"));
		breakBlock(place);
		assertTrue(platform.logged().getFirst().startsWith("Error in Test.java (ruby_ore): NumberFormatException"), platform.logged().toString());
		dropped();
		runtime.listen(BlockBreakEvent.class, EventPriority.NORMAL, event -> event.setCancelled(true));
		ruby.onBreak((_, _) -> heard.add("again"));
		breakBlock(place);
		assertEquals(List.of(), dropped());
		assertEquals(1, heard.size());
	}

	@Test
	void theyWaitForTheirScript() throws Throwable {
		startWithRuby();
		ruby.onClick(_ -> heard.add("clicked")).onBreak((_, _) -> heard.add("broken"));
		runtime.close();
		assertNull(Script.customBlock(place));
		assertNull(Script.customBlock("ruby_ore"));
		steve.lookingAt = place;
		platform.tick(1);
		assertEquals(0, platform.blocks.speeds.get(player));
		assertTrue(breakBlock(place).isCancelled());
		steve.mode = GameMode.CREATIVE;
		assertFalse(breakBlock(place).isCancelled());
		rightClick(place);
		assertSame(Material.AIR, world.block(1, 65, 1).getType());
		assertEquals(List.of(place), explode(ExplosionResult.DESTROY, place));
		start(another(), script -> assertTrue(script.customBlock("ruby_ore", "ruby.png").is(place)));
		assertEquals(List.of(), heard);
	}

	/** @return the blocks that are still there after an explosion a bit south of them */
	private List<Block> explode(ExplosionResult result, Block... blocks) {
		List<Block> hit = new ArrayList<>(List.of(blocks));
		platform.fire(new EntityExplodeEvent(player, world.at(1.5, 64.5, 3.5), hit, 1, result));
		// This is what the server does then.
		if (result == ExplosionResult.DESTROY) hit.forEach(block -> block.setType(Material.AIR));
		return Stream.of(blocks).filter(block -> block.getType() != Material.AIR).toList();
	}

	@Test
	void explosionsBreakSoftOnes() throws Throwable {
		startWithRuby();
		Block stone = world.block(2, 64, 1);
		stone.setType(Material.STONE);
		assertEquals(List.of(place, stone), explode(ExplosionResult.TRIGGER_BLOCK, place, stone));
		assertEquals(List.of(), explode(ExplosionResult.DESTROY, place, stone));
		assertEquals(List.of("TRIAL_KEY <red>Ruby ore at 1 64 1"), dropped());
		ruby.place(place);
		stone.setType(Material.STONE);
		List<Block> hit = new ArrayList<>(List.of(place, stone));
		platform.fire(new BlockExplodeEvent(world.block(1, 64, 5), null, hit, 0, ExplosionResult.DESTROY_WITH_DECAY));
		assertEquals(List.of(stone), hit);
		assertSame(Material.AIR, place.getType());
		assertEquals(List.of(), dropped());
	}

	@Test
	void explosionsTakeTheirVariablesToo() throws Throwable {
		startWithRuby();
		BlockVariables.of(place).set("owner", "Steve");
		explode(ExplosionResult.DESTROY, place);
		ruby.place(place);
		assertFalse(BlockVariables.of(place).has("owner"));
	}

	@Test
	void nothingBreaksBehindToughOnes() throws Throwable {
		startWithRuby();
		platform.blocks.tough.add(Material.OBSIDIAN);
		ruby.like(Material.OBSIDIAN);
		Block behind = world.block(1, 64, 0);
		Block beside = world.block(4, 64, 1);
		Block before = world.block(3, 64, 2);
		for (Block block : List.of(behind, beside, before)) block.setType(Material.STONE);
		assertEquals(List.of(place, behind), explode(ExplosionResult.DESTROY, place, behind, beside, before));
		assertEquals(List.of(), dropped());
	}

	@Test
	void pistonsKnowWhatIsHeavy() throws Throwable {
		startWithRuby();
		Block piston = world.block(1, 64, 0);
		for (boolean isHeavy : List.of(false, true)) {
			if (isHeavy) platform.blocks.tough.add(Material.OAK_PLANKS);
			BlockPistonExtendEvent push = new BlockPistonExtendEvent(piston, List.of(world.block(1, 64, 2), place), BlockFace.SOUTH);
			BlockPistonRetractEvent pull = new BlockPistonRetractEvent(piston, List.of(place), BlockFace.NORTH);
			platform.fire(push);
			platform.fire(pull);
			assertEquals(isHeavy, push.isCancelled());
			assertEquals(isHeavy, pull.isCancelled());
		}
	}

	@Test
	void otherThingsBreakThemToo() throws Throwable {
		startWithRuby();
		for (boolean drops : List.of(false, true)) {
			BlockDestroyEvent event = new BlockDestroyEvent(place, FakeWorld.data("minecraft:air"), place.getBlockData(), 0, drops);
			platform.fire(event);
			assertFalse(event.willDrop());
			assertEquals(drops ? 1 : 0, dropped().size());
		}
	}

	private void walk(double x, double y, double z) {
		Location to = world.at(x, y, z);
		platform.fire(new PlayerMoveEvent(player, steve.place, to));
		steve.place = to;
	}

	@Test
	void stepsRunCode() throws Throwable {
		startWithRuby();
		assertTrue(platform.listeners.stream().noneMatch(listening -> listening.type() == PlayerMoveEvent.class));
		ruby.onStep(who -> heard.add(who.getName()));
		Block next = world.block(2, 64, 1);
		ruby.place(next);
		walk(1.2, 65, 1.5);
		walk(1.8, 65, 1.5);
		assertEquals(List.of("Steve"), heard);
		ruby.onStep((_, block) -> heard.add("on " + block));
		walk(2.2, 65, 1.5);
		// A jump, and then on the ground next to it.
		walk(2.2, 65.4, 1.5);
		walk(2.2, 65, 1.5);
		walk(3.2, 65, 1.5);
		walk(3.2, 64, 1.5);
		assertEquals(List.of("Steve", "on 2 64 1", "on 2 64 1"), heard);
	}

	@Test
	void theMiddleMouseButtonPicksIt() throws Throwable {
		startWithRuby();
		platform.fire(new PlayerPickBlockEvent(player, place, new FakeItem("mushroom"), false, 0, -1));
		platform.fire(new PlayerPickBlockEvent(player, world.block(9, 9, 9), new FakeItem("air"), false, 0, -1));
		assertEquals(1, platform.blocks.picked.size());
		assertTrue(ruby.is(platform.blocks.picked.getFirst()));
	}

	@Test
	void normalRecipesDontTakeThem() throws Throwable {
		startWithRuby();
		ItemStack item = ruby.item();
		assertFalse(works("minecraft:end_rod", item));
		assertTrue(works("minecraft:end_rod", new FakeItem("fruit")));
		assertTrue(works("script.java:test/x", item));
		assertFalse(worksInCrafter("minecraft:end_rod", item));
		assertTrue(worksInCrafter("minecraft:end_rod", new FakeItem("fruit")));
		assertTrue(worksInCrafter("script.java:test/x", item));
		// Also not while its script has a mistake.
		runtime.close();
		assertFalse(works("minecraft:end_rod", item));
		assertFalse(worksInCrafter("minecraft:end_rod", item));
	}

	/** The same goes for items that scripts made up. */
	@Test
	void normalRecipesDontTakeOwnItems() throws Throwable {
		start(script -> {
			ItemStack gem = script.customItem("gem", new FakeItem("diamond")).item();
			for (String recipe : List.of("minecraft:diamond_block", "script.java:test/x")) {
				boolean isOurs = !recipe.startsWith("minecraft");
				assertEquals(isOurs, works(recipe, gem));
				assertEquals(isOurs, worksInCrafter(recipe, gem));
				assertTrue(works(recipe, new FakeItem("diamond")));
				assertTrue(worksInCrafter(recipe, new FakeItem("diamond")));
			}
		});
	}

	private static CraftingRecipe recipe(String name) {
		return new ShapelessRecipe(NamespacedKey.fromString(name), new FakeItem("result"));
	}

	private boolean worksInCrafter(String recipe, ItemStack item) {
		Inventory inventory = FakeWorld.proxy(Inventory.class, (_, _, _) -> new ItemStack[] {null, item});
		Container crafter = FakeWorld.proxy(Container.class, (_, _, _) -> inventory);
		CrafterCraftEvent event = new CrafterCraftEvent(FakeWorld.proxy(Block.class, (_, _, _) -> crafter), recipe(recipe), new FakeItem("result"));
		platform.fire(event);
		return !event.isCancelled();
	}

	private boolean works(String recipe, ItemStack item) {
		ItemStack[] result = {new FakeItem("result")};
		CraftingInventory grid = (CraftingInventory) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {CraftingInventory.class},
				(_, method, args) -> switch (method.getName()) {
					case "getRecipe" -> recipe(recipe);
					case "getMatrix" -> new ItemStack[] {null, item};
					case "setResult" -> {
						result[0] = (ItemStack) args[0];
						yield null;
					}
					default -> throw new UnsupportedOperationException(method.toString());
				});
		platform.fire(new PrepareItemCraftEvent(grid, null, false));
		return result[0] != null;
	}

	@Test
	void mistakesAreExplained() throws Throwable {
		start(script -> {
			assertEquals("'ruby ore' can't be the name of a block. Use letters, numbers, - and _, like \"ruby_ore\".",
					error(() -> script.customBlock("ruby ore", "ruby.png")));
			assertEquals("There's no \"rubin.png\" in the folder plugins/script.java/pack. It has front.png, ruby.png, tada.ogg, top.png.",
					error(() -> script.customBlock("ruby_ore", "rubin.png")));
			ScriptBlock block = script.customBlock("ruby_ore", "ruby.png");
			assertEquals("tada.ogg isn't a picture.", error(() -> block.top("tada.ogg")));
			assertEquals("Material.STICK isn't a block.", error(() -> block.like(Material.STICK)));
			assertEquals("It can't be from 5 to 3. Write the lower number first.", error(() -> block.xp(5, 3)));
			block.turned().top("top.png");
			assertEquals(new BlockKinds.Look("ruby.png", "top.png", null, null, true), block.look());
			assertEquals("The block 'ruby_ore' has a front, so it can't be turned() too.", error(() -> block.front("front.png")));
			ScriptBlock oven = script.customBlock("oven", "ruby.png").front("front.png");
			assertEquals("The block 'oven' has a front, so it can't be turned() too.", error(oven::turned));
		});
		start(another(), script -> assertEquals("Test.java already has a block with the name 'ruby_ore'. Take another name for this one, or take it out there first.",
				error(() -> script.customBlock("Ruby_Ore", "ruby.png"))));
		runtime.close();
		start(another(), script -> script.customBlock("ruby_ore", "ruby.png"));
	}

	@Test
	void whenThereIsNoRoomItSaysWhere() {
		RuntimeException error = assertThrows(IllegalStateException.class, () -> start(script -> {
			for (int i = 0; i < 100; i++) script.customBlock("block" + i, "ruby.png");
		}));
		assertTrue(error.getMessage().startsWith("There's no room for the block 'block82'."), error.getMessage());
		assertTrue(Stream.of(error.getStackTrace()).anyMatch(line -> line.getClassName().contains("OwnBlockTest")));
		assertEquals(List.of(), platform.blocks().all.names());
	}
}
