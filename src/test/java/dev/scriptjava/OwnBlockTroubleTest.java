package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.destroystokyo.paper.event.block.BlockDestroyEvent;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import org.bukkit.ExplosionResult;
import org.bukkit.Material;
import org.bukkit.TreeType;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Fireball;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.ExplosionPrimeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** What can happen to own blocks: explosions, beds, sand, pistons, worlds that close, and a broken blocks.yml. */
class OwnBlockTroubleTest extends RunningScriptTest {
	@TempDir
	Path folder;
	private final FakeWorld world = new FakeWorld("world");
	private final FakeSender steve = FakeSender.player("Steve");
	private final Player player = steve.player();
	private final Block place = world.block(1, 64, 1);
	private ScriptBlock ruby;
	private ScriptBlock other;
	private ScriptBlock fern;

	@BeforeEach
	void setUpServer() throws IOException {
		ImageIO.write(new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB), "png", folder.resolve("ruby.png").toFile());
		Files.writeString(folder.resolve("chair.json"), "{\"elements\": []}");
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

	private void begin() throws Throwable {
		start(script -> {
			ruby = script.customBlock("ruby_ore", "ruby.png", "<red>Ruby ore");
			other = script.customBlock("empty_ore", "ruby.png");
			fern = script.customBlock("fern", "chair.json").solid(false);
		});
	}

	private long shown() {
		return platform.spawned.stream().filter(entity -> entity.there && entity.entity() instanceof ItemDisplay).count();
	}

	/** The server says nothing about the parts of a world that closes, and the entities in it stay valid. */
	@Test
	void aClosedWorldIsForgotten() throws Throwable {
		begin();
		FakeWorld arena = new FakeWorld("arena");
		fern.place(arena.block(1, 64, 1));
		platform.tick(1);
		assertEquals(1, shown());
		platform.fire(new WorldUnloadEvent(arena.world()));
		platform.isLoaded = false;
		platform.tick(200);
		assertEquals(0, shown());
	}

	/** The numbers are from a real server, for the blocks that they're like. It wants to break nearly all of them, because mushrooms are soft. */
	@Test
	void anExplosionBreaksAsMuchAsOfRealBlocks() throws Throwable {
		begin();
		platform.blocks.tough.add(Material.OBSIDIAN);
		assertAbout(9, () -> brokenBy(TNTPrimed.class, 4, Material.STONE));
		assertAbout(21, () -> brokenBy(TNTPrimed.class, 4, Material.OAK_PLANKS));
		assertAbout(104, () -> brokenBy(TNTPrimed.class, 4, Material.DIRT));
		assertEquals(0, brokenBy(TNTPrimed.class, 4, Material.OBSIDIAN));
		assertAbout(9, () -> brokenBy(Creeper.class, 3, Material.OAK_PLANKS));
		assertAbout(9, () -> brokenBy(Fireball.class, 1, Material.DIRT));
		assertEquals(0, brokenBy(Fireball.class, 1, Material.STONE));
	}

	private void assertAbout(int expected, Supplier<Long> count) {
		double average = Stream.generate(count).limit(10).mapToLong(Long::longValue).average().orElseThrow();
		assertTrue(average > expected * 0.8 && average < expected * 1.2, average + " and not " + expected);
	}

	/** How many blocks break when it explodes on ground that's all own blocks. */
	private long brokenBy(Class<? extends Entity> type, float power, Material like) {
		ruby.like(like);
		List<Block> ground = new ArrayList<>();
		for (int x = -4; x <= 4; x++) for (int y = 59; y < 64; y++) for (int z = -4; z <= 4; z++) ground.add(world.block(x, y, z));
		ground.forEach(ruby::place);
		Entity entity = new FakeEntity(type, world.at(0.5, type == Fireball.class ? 64.3 : 64, 0.5)).entity();
		platform.fire(new ExplosionPrimeEvent(entity, power, false));
		platform.fire(new EntityExplodeEvent(entity, entity.getLocation(), new ArrayList<>(ground), 0, ExplosionResult.DESTROY));
		return ground.stream().filter(block -> !ruby.is(block)).count();
	}

	/** Without that event, its yield says how strong it is. */
	@Test
	void anExplosionOfAPluginIsAsStrongAsItsYieldSays() throws Throwable {
		begin();
		ruby.like(Material.STONE);
		for (int power : List.of(1, 4)) {
			ruby.place(place);
			platform.fire(new BlockExplodeEvent(world.block(1, 65, 1), null, new ArrayList<>(List.of(place)), 1f / power, ExplosionResult.DESTROY_WITH_DECAY));
			assertEquals(power == 1, ruby.is(place));
		}
	}

	/** The server would also break this stone, because it thinks that the block before it is soft. */
	@Test
	void ownBlocksProtectWhatIsBehindThem() throws Throwable {
		begin();
		ruby.like(Material.STONE);
		for (int y = 63; y <= 65; y++) for (int z = 0; z <= 2; z++) ruby.place(world.block(1, y, z));
		Block behind = world.block(0, 64, 1);
		Block beside = world.block(2, 64, 3);
		List<Block> stones = List.of(behind, beside);
		stones.forEach(block -> block.setType(Material.STONE));
		List<Block> hit = new ArrayList<>(stones);
		hit.add(place);
		platform.fire(new BlockExplodeEvent(world.block(3, 64, 1), null, hit, 0, ExplosionResult.DESTROY));
		assertEquals(List.of(beside), hit);
		assertFalse(ruby.is(place));
	}

	/** Like after a restart of the server with this in blocks.yml. */
	private void restartWith(String file) throws IOException {
		runtime.close();
		Files.writeString(platform.blocksFile, file);
		platform.restartBlocks();
		setUpRuntime();
	}

	/** The script can't load then, and its blocks have to wait for it like always. */
	@Test
	void aMistakeInTheFileDoesntGiveBlocksAway() throws Throwable {
		begin();
		ruby.place(place);
		restartWith(Files.readString(platform.blocksFile) + "\n\tmoon: {");
		assertThrows(IllegalStateException.class, this::begin);
		BlockBreakEvent event = new BlockBreakEvent(place, player);
		platform.fire(event);
		assertTrue(event.isCancelled(), "a player in survival mode breaks it, and mushrooms fall out: " + event.isDropItems());
	}

	/** The plugin never writes an empty file, so it's one that got lost. */
	@Test
	void anEmptyFileDoesntMixUpBlocks() throws Throwable {
		begin();
		ruby.place(place);
		restartWith("");
		// Else the first one that comes along would get the kind of ruby ore.
		String message = assertThrows(IllegalStateException.class, () -> start(script -> script.customBlock("empty_ore", "ruby.png"))).getMessage();
		assertEquals("plugins/script.java/blocks.yml is empty, but it has to say which block in your worlds is which. Put one from a backup there, and restart"
				+ " the server. Only delete it when you have no backup, because then your blocks can turn into each other.", message);
	}

	@Test
	void anotherBlockHasNoVariables() throws Throwable {
		begin();
		ruby.place(place);
		BlockVariables.of(place).set("hits", 5);
		other.place(place);
		assertFalse(BlockVariables.of(place).has("hits"));
	}

	/** A right click with a stone in the hand. The server refuses it, and that's right. */
	@Test
	void itKeepsItsVariablesWhenSomeoneClicksOnItWithABlock() throws Throwable {
		begin();
		platform.listen(new Listener() {}, BlockPlaceEvent.class, EventPriority.LOWEST, new BlockVariables(Runnable::run)::onPlace);
		fern.place(place);
		BlockVariables.of(place).set("owner", "Steve");
		assertFalse(platform.blocks.place(player, place, place, FakeWorld.data("minecraft:stone"), null, EquipmentSlot.HAND));
		assertTrue(fern.is(place));
		assertTrue(BlockVariables.of(place).has("owner"));
	}

	@Test
	void itKeepsItsVariablesWhenItGetsSolid() throws Throwable {
		begin();
		fern.place(place);
		BlockVariables.of(place).set("owner", "Steve");
		fern.solid(true);
		platform.blocks().models.check("fern");
		assertTrue(fern.is(place));
		assertTrue(BlockVariables.of(place).has("owner"));
	}

	private BlockState state(Block block) {
		Material type = block.getType();
		return FakeWorld.proxy(BlockState.class, (_, method, _) -> switch (method.getName()) {
			case "getType" -> type;
			case "getBlock" -> block;
			default -> throw new UnsupportedOperationException(method.toString());
		});
	}

	/** The server puts everything that's left in this list into the world. */
	@Test
	void mushroomsDontGrowIntoThem() throws Throwable {
		begin();
		ruby.place(place);
		List<BlockState> cap = new ArrayList<>(List.of(state(place), state(world.block(1, 65, 1))));
		platform.fire(new StructureGrowEvent(world.at(3, 61, 1), TreeType.RED_MUSHROOM, true, player, cap));
		assertEquals(1, cap.size());
	}

	/** The foot of the bed is the first one in the event, and the head goes where the fern is. */
	@Test
	void theHeadOfABedDoesntTakeItsPlace() throws Throwable {
		begin();
		fern.place(place);
		Block foot = world.block(1, 64, 2);
		BlockMultiPlaceEvent event = new BlockMultiPlaceEvent(List.of(state(foot), state(place)), foot, new FakeItem("bed"), player, true, EquipmentSlot.HAND);
		platform.fire(event);
		assertTrue(event.isCancelled());
	}

	/** The server asks this event, and puts the sand there then. */
	@Test
	void sandDoesntSwallowIt() throws Throwable {
		begin();
		fern.place(place);
		platform.tick(1);
		FakeEntity sand = new FakeEntity(FallingBlock.class, world.at(1.5, 64, 1.5));
		EntityChangeBlockEvent event = new EntityChangeBlockEvent(sand.entity(), place, FakeWorld.data("minecraft:sand"));
		platform.fire(event);
		if (!event.isCancelled()) place.setType(Material.SAND);
		platform.tick(1);
		assertTrue(fern.is(place) || !platform.blocks.dropped.isEmpty(), "it's gone, and nothing fell out");
	}

	@Test
	void withoutItsScriptItStaysWhereItIs() throws Throwable {
		begin();
		ruby.like(Material.OBSIDIAN).place(place);
		platform.blocks.tough.add(Material.OBSIDIAN);
		runtime.close();
		BlockPistonExtendEvent push = new BlockPistonExtendEvent(world.block(1, 64, 0), List.of(place), BlockFace.SOUTH);
		platform.fire(push);
		BlockDestroyEvent wither = new BlockDestroyEvent(place, FakeWorld.data("minecraft:air"), place.getBlockData(), 0, true);
		platform.fire(wither);
		assertTrue(push.isCancelled(), "a piston pushes it");
		assertFalse(!wither.isCancelled() && wither.willDrop(), "mushrooms fall out");
	}

	/** Someone who comes later says no. */
	@Test
	void nothingFallsOutWhenTheBlockStays() throws Throwable {
		begin();
		ruby.place(place);
		runtime.listen(BlockBreakEvent.class, EventPriority.HIGHEST, event -> event.setCancelled(true));
		platform.fire(new BlockBreakEvent(place, player));
		assertTrue(ruby.is(place));
		assertEquals(List.of(), platform.blocks.dropped);
	}

	@Test
	void anExplosionThatDoesntHappenBreaksNothing() throws Throwable {
		begin();
		ruby.place(place);
		runtime.listen(EntityExplodeEvent.class, EventPriority.HIGHEST, event -> event.setCancelled(true));
		platform.fire(new EntityExplodeEvent(player, world.at(1.5, 64.5, 5.5), new ArrayList<>(List.of(place)), 1, ExplosionResult.DESTROY));
		assertTrue(ruby.is(place));
	}

	private void click(EquipmentSlot hand) {
		platform.fire(new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, null, place, BlockFace.UP, hand));
	}

	/** For example when it reads a file. */
	@Test
	void oneClickRunsTheCodeOnceAlsoWhenItTakesLonger() throws Throwable {
		begin();
		ruby.place(place);
		ruby.onClick(_ -> {
			heard.add("clicked");
			platform.tick(3);
		});
		click(EquipmentSlot.HAND);
		click(EquipmentSlot.OFF_HAND);
		assertEquals(List.of("clicked"), heard);
	}

	@Test
	void theyGetUpWhereTheyStoodOnACarpet() throws Throwable {
		TestScript script = start(_ -> {});
		Block stairs = world.block(5, 64, 5);
		stairs.setType(Material.STONE);
		world.block(5, 64, 3).setType(Material.RED_CARPET);
		steve.place = world.at(5.5, 64.0625, 3.5);
		script.sit(player, stairs, 0.5);
		platform.tick(1);
		steve.vehicle = null;
		steve.place = world.at(5.5, 65, 5.5);
		platform.tick(1);
		assertEquals("5.5 64.0625 3.5", steve.place.getX() + " " + steve.place.getY() + " " + steve.place.getZ());
	}
}
