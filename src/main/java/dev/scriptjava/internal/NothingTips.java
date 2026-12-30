package dev.scriptjava.internal;

import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.TreePath;
import dev.scriptjava.internal.AnalyzedCode.Runner;
import dev.scriptjava.internal.CodeTips.Tip;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;

/** About values that are null now and then, and that are used without a look at that. */
final class NothingTips {
	/**
	 * @param when it's null, like "when their hand is empty"
	 * @param checked what else in the code says that it's there
	 */
	record Nothing(String when, String checked) {}

	static final Map<String, Nothing> NOTHING = Map.ofEntries(
			nothing("org.bukkit.event.player.PlayerInteractEvent.getItem", "when their hand is empty", "\\.(?:hasItem|getMaterial)\\("),
			nothing("org.bukkit.event.player.PlayerInteractEvent.getClickedBlock", "when they click into the air", "_BLOCK\\b|\\bPHYSICAL\\b|\\.hasBlock\\("),
			nothing("org.bukkit.event.inventory.InventoryClickEvent.getCurrentItem", "when they click next to the window", "\\.getClickedInventory\\("),
			nothing("org.bukkit.event.inventory.InventoryClickEvent.getClickedInventory", "when they click next to the window", "\\.getCurrentItem\\("),
			nothing("org.bukkit.inventory.Inventory.getItem", "when that slot is empty", "\\.isEmpty\\("),
			nothing("org.bukkit.inventory.PlayerInventory.getHelmet", "when they don't wear one", ""),
			nothing("org.bukkit.inventory.PlayerInventory.getChestplate", "when they don't wear one", ""),
			nothing("org.bukkit.inventory.PlayerInventory.getLeggings", "when they don't wear any", ""),
			nothing("org.bukkit.inventory.PlayerInventory.getBoots", "when they don't wear any", ""),
			nothing("org.bukkit.entity.LivingEntity.getKiller", "when no player did it", ""),
			nothing("org.bukkit.entity.LivingEntity.getTargetBlockExact", "when there's no block that near", ""),
			nothing("org.bukkit.entity.LivingEntity.getTargetEntity", "when there's nobody that near", ""),
			nothing("org.bukkit.entity.Entity.getLastDamageCause", "when nothing hurt them yet", ""),
			nothing("org.bukkit.entity.Entity.getVehicle", "when they don't sit on anything", "\\.isInsideVehicle\\("),
			nothing("org.bukkit.Bukkit.getPlayer", "when they aren't online", ""),
			nothing("org.bukkit.Bukkit.getPlayerExact", "when they aren't online", ""),
			nothing("org.bukkit.Server.getPlayer", "when they aren't online", ""),
			nothing("org.bukkit.OfflinePlayer.getPlayer", "when they aren't online", "\\.isOnline\\("),
			nothing("dev.scriptjava.Script.player", "when they aren't online", ""));

	private final AnalyzedCode code;
	/** Variables that have one of those from the start, and never anything else. */
	private final Map<Element, MethodInvocationTree> variables = new HashMap<>();
	/** The first place says it all. */
	private final Set<String> told = new HashSet<>();

	NothingTips(AnalyzedCode code) {
		this.code = code;
	}

	private static Map.Entry<String, Nothing> nothing(String method, String when, String checked) {
		return Map.entry(method, new Nothing(when, checked));
	}

	private Nothing of(MethodInvocationTree call) {
		ExecutableElement method = code.methodOf(call);
		return method == null ? null : NOTHING.get(AnalyzedCode.ownerOf(method) + "." + method.getSimpleName());
	}

	/** ItemStack item = event.getItem(); */
	void variable(Element variable, ExpressionTree value) {
		if (AnalyzedCode.inside(value) instanceof MethodInvocationTree call && of(call) != null && !code.isChanged(variable)) variables.put(variable, call);
	}

	/** event.getItem().getType(), or item.getType() when that's where it's from. */
	Tip used(MemberSelectTree select, TreePath path) {
		ExpressionTree value = AnalyzedCode.inside(select.getExpression());
		MethodInvocationTree call = value instanceof MethodInvocationTree direct ? direct
				: value instanceof IdentifierTree ? variables.get(code.elementOf(value)) : null;
		Nothing nothing = call == null ? null : of(call);
		if (nothing == null) return null;
		List<Runner> runners = code.runnersOf(path);
		Tree around = code.codeAround(path);
		// Who calls another method may have looked already.
		if (around == null || !(runners.isEmpty() ? around instanceof MethodTree method && method.getName().contentEquals("load") : runners.getLast().isOurs())) return null;
		// With an own item in onRightClick(...), there is one.
		if (AnalyzedCode.ownerOf(code.methodOf(call)).startsWith("org.bukkit.event.") && (runners.isEmpty() || !runners.getLast().method().equals("on"))) return null;
		String before = withoutSpaces(code.bareText(code.startOf(around), code.startOf(select)));
		String text = withoutSpaces(code.bareText(code.startOf(value), code.endOf(value)));
		if (!nothing.checked.isEmpty() && Pattern.compile(nothing.checked).matcher(before).find() || isChecked(before, text)) return null;
		if (!told.add(code.startOf(around) + text)) return null;
		String name = code.shortTextOf(value, "This");
		return new Tip(code.startOf(value), name + " is null " + nothing.when + ". Look first: if (" + (name.equals("This") ? "..." : name) + " != null) { ... }");
	}

	/** Only the ones between two words stay. */
	private static String withoutSpaces(String code) {
		return code.replaceAll("\\s+", " ").replaceAll(" ?(\\W) ?", "$1");
	}

	/** Whether the code before it looks if it's null, also in another variable. */
	private static boolean isChecked(String before, String value) {
		String text = Pattern.quote(value);
		return Pattern.compile("(?<![\\w.])" + text + "(?:[!=]=|instanceof|\\)?;)|[!=]=" + text + "|(?:nonNull|isNull|requireNonNull|ofNullable|equals)\\(" + text)
				.matcher(before).find();
	}
}
