package dev.scriptjava.internal;

import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.BindingPatternTree;
import com.sun.source.tree.BlockTree;
import com.sun.source.tree.BreakTree;
import com.sun.source.tree.CaseLabelTree;
import com.sun.source.tree.CaseTree;
import com.sun.source.tree.ConditionalExpressionTree;
import com.sun.source.tree.ConstantCaseLabelTree;
import com.sun.source.tree.ContinueTree;
import com.sun.source.tree.EmptyStatementTree;
import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.IfTree;
import com.sun.source.tree.InstanceOfTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.PatternCaseLabelTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.StatementTree;
import com.sun.source.tree.SwitchExpressionTree;
import com.sun.source.tree.SwitchTree;
import com.sun.source.tree.ThrowTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TypeCastTree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.tree.YieldTree;
import com.sun.source.util.TreePath;
import dev.scriptjava.internal.CodeTips.Tip;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.lang.model.element.Element;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeMirror;

/** About events that are never for players, in code that waits for one. */
final class EventTips {
	private static final String THINGS = "%s is for mobs and things, and never for players. ";
	private static final String PROJECTILE = "%2$s.getEntity() is the projectile, like an arrow, and never a player. ";
	/**
	 * Events that never have a player in getEntity(), and what to say about them. The first %s is the event, and the second one what the
	 * code calls it. One that extends another one comes before it.
	 */
	private static final List<Map.Entry<String, String>> WITHOUT_PLAYERS = List.of(
			Map.entry("org.bukkit.event.entity.ItemSpawnEvent", "%s is for items, and never for players. When someone drops one, that's PlayerDropItemEvent."),
			Map.entry("org.bukkit.event.entity.ProjectileLaunchEvent", PROJECTILE + "%2$s.getEntity().getShooter() is who shot it."),
			Map.entry("org.bukkit.event.entity.EntitySpawnEvent", THINGS + "When someone joins, that's PlayerJoinEvent, and after a death it's PlayerRespawnEvent."),
			Map.entry("org.bukkit.event.entity.EntityRemoveEvent", THINGS + "When someone leaves, that's PlayerQuitEvent, and when they die it's PlayerDeathEvent."),
			Map.entry("org.bukkit.event.entity.EntityPortalEvent", THINGS + "For them it's PlayerPortalEvent."),
			Map.entry("org.bukkit.event.entity.EntityTeleportEvent", THINGS + "For them it's PlayerTeleportEvent."),
			Map.entry("io.papermc.paper.event.entity.EntityMoveEvent", THINGS + "For them it's PlayerMoveEvent."),
			Map.entry("org.bukkit.event.entity.EntityTargetEvent", "%2$s.getEntity() is the mob, and never a player. %2$s.getTarget() is who it goes after."),
			Map.entry("org.bukkit.event.entity.ProjectileHitEvent", PROJECTILE + "%2$s.getHitEntity() is who it hit, and %2$s.getEntity().getShooter() who shot it."));

	private final AnalyzedCode code;
	/** The events that have a tip. The first place says it all. */
	private final Set<Element> told = new HashSet<>();

	EventTips(AnalyzedCode code) {
		this.code = code;
	}

	/** event.getEntity() instanceof Player, event.getEntityType() == EntityType.PLAYER, or (Player) event.getEntity() */
	Tip noPlayer(ExpressionTree check, TreePath path) {
		ExpressionTree entity = switch (check) {
			case InstanceOfTree is when isPlayer(is.getType()) -> is.getExpression();
			case TypeCastTree cast when isPlayer(cast.getType()) -> cast.getExpression();
			case BinaryTree both when both.getKind() == Tree.Kind.EQUAL_TO || both.getKind() == Tree.Kind.NOT_EQUAL_TO -> comparedWithPlayer(both.getLeftOperand(), both.getRightOperand());
			case MethodInvocationTree call when isCall(call, "equals") -> comparedWithPlayer(AnalyzedCode.receiverOf(call), call.getArguments().getFirst());
			default -> null;
		};
		if (entity == null) return null;
		boolean isWanted = check instanceof TypeCastTree || isWanted(path, check.getKind() != Tree.Kind.NOT_EQUAL_TO);
		return isWanted ? tip(check, entity) : null;
	}

	/** switch (event.getEntityType()) { case PLAYER -> ...; } */
	Tip noPlayer(CaseTree each, TreePath path) {
		if (each.getLabels().stream().noneMatch(this::isForPlayer)) return null;
		boolean isWanted = each.getBody() != null ? doesSomething(each.getBody()) : each.getStatements().stream().anyMatch(this::doesSomething);
		Tree user = path.getParentPath().getLeaf();
		return isWanted ? tip(each, user instanceof SwitchTree tree ? tree.getExpression() : ((SwitchExpressionTree) user).getExpression()) : null;
	}

	/** The tip when an entity, or its type, is from one of those events. */
	private Tip tip(Tree at, ExpressionTree entity) {
		ExpressionTree event = eventOf(entity);
		TypeMirror type = event == null ? null : code.typeOf(event);
		String text = WITHOUT_PLAYERS.stream().filter(each -> code.isA(type, each.getKey())).map(Map.Entry::getValue).findFirst().orElse(null);
		return text == null || !told.add(code.elementOf(event)) ? null : new Tip(code.startOf(at), text.formatted(code.nameOf(type), code.shortTextOf(event, "event")));
	}

	/** The event that an entity or its type is from, like "event" in event.getEntity().getType(). Null when it's from something else. */
	private ExpressionTree eventOf(ExpressionTree value) {
		ExpressionTree from = AnalyzedCode.inside(value);
		if (from instanceof IdentifierTree) {
			ExpressionTree first = code.valueOf(code.elementOf(from));
			return first == null ? null : eventOf(first);
		}
		if (!(from instanceof MethodInvocationTree call) || !(call.getMethodSelect() instanceof MemberSelectTree select)) return null;
		return switch (select.getIdentifier().toString()) {
			case "getEntity", "getEntityType" -> select.getExpression();
			case "getType" -> eventOf(select.getExpression());
			default -> null;
		};
	}

	private boolean isPlayer(Tree type) {
		return code.isA(code.typeOf(type), "org.bukkit.entity.Player");
	}

	/** case PLAYER, or case Player player */
	private boolean isForPlayer(CaseLabelTree label) {
		return switch (label) {
			case ConstantCaseLabelTree constant -> isPlayerType(constant.getConstantExpression());
			case PatternCaseLabelTree pattern -> pattern.getPattern() instanceof BindingPatternTree type && isPlayer(type.getVariable().getType());
			default -> false;
		};
	}

	/** EntityType.PLAYER */
	private boolean isPlayerType(ExpressionTree value) {
		return code.elementOf(value) instanceof VariableElement type && type.getSimpleName().contentEquals("PLAYER") && code.isA(type.asType(), "org.bukkit.entity.EntityType");
	}

	/** The other one when one of them is EntityType.PLAYER, or null. */
	private ExpressionTree comparedWithPlayer(ExpressionTree one, ExpressionTree other) {
		return isPlayerType(other) ? one : isPlayerType(one) ? other : null;
	}

	/** Whether it's something.method(value). */
	private boolean isCall(MethodInvocationTree call, String method) {
		return call.getArguments().size() == 1 && call.getMethodSelect() instanceof MemberSelectTree select && select.getIdentifier().contentEquals(method);
	}

	/**
	 * Whether there's code that waits for a player. When it only leaves players out, it does what it should.
	 *
	 * @param path of something that's true or false
	 * @param forPlayer what it would be for a player
	 */
	private boolean isWanted(TreePath path, boolean forPlayer) {
		TreePath user = path.getParentPath();
		return switch (user.getLeaf()) {
			case ParenthesizedTree _ -> isWanted(user, forPlayer);
			// Only ! can be in front of something that's true or false.
			case UnaryTree _ -> isWanted(user, !forPlayer);
			// if (!(entity instanceof Player) && ...) return; lets others go on too.
			case BinaryTree both when both.getKind() == Tree.Kind.CONDITIONAL_OR || both.getKind() == Tree.Kind.CONDITIONAL_AND && forPlayer -> isWanted(user, forPlayer);
			// boolean isPlayer = event.getEntity() instanceof Player;
			case VariableTree variable -> code.staysTheSame(code.elementOf(variable)) && code.usesOf(code.elementOf(variable)).stream().anyMatch(use -> isWanted(use, forPlayer));
			case MethodInvocationTree call -> forPlayer && isCall(call, "setCancelled");
			case ConditionalExpressionTree either when either.getCondition() == path.getLeaf() -> doesSomething(forPlayer ? either.getTrueExpression() : either.getFalseExpression());
			case IfTree tree when forPlayer -> doesSomething(tree.getThenStatement());
			case IfTree tree when tree.getElseStatement() != null -> doesSomething(tree.getElseStatement());
			// if (!(event.getEntity() instanceof Player player)) return;
			case IfTree tree -> isEnd(tree.getThenStatement()) && user.getParentPath().getLeaf() instanceof BlockTree block
					&& block.getStatements().stream().skip(block.getStatements().indexOf(tree) + 1).anyMatch(this::doesSomething);
			default -> false;
		};
	}

	/** Whether it's more than a way out, like return; or event.setCancelled(false); */
	private boolean doesSomething(Tree tree) {
		return switch (tree) {
			case BlockTree block -> block.getStatements().stream().anyMatch(this::doesSomething);
			case IfTree either -> doesSomething(either.getThenStatement()) || either.getElseStatement() != null && doesSomething(either.getElseStatement());
			case ExpressionStatementTree statement -> doesSomething(statement.getExpression());
			case MethodInvocationTree call when isCall(call, "setCancelled") -> !(call.getArguments().getFirst() instanceof LiteralTree value && Boolean.FALSE.equals(value.getValue()));
			case ReturnTree _, YieldTree _, BreakTree _, ContinueTree _, EmptyStatementTree _, LiteralTree _ -> false;
			default -> true;
		};
	}

	/** Whether the code behind it surely doesn't run. */
	private static boolean isEnd(StatementTree statement) {
		return switch (statement) {
			case BlockTree block -> !block.getStatements().isEmpty() && isEnd(block.getStatements().getLast());
			case ReturnTree _, BreakTree _, ContinueTree _, ThrowTree _ -> true;
			default -> false;
		};
	}
}
