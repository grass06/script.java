package dev.scriptjava;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.MultiThreadIoEventLoopGroup;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.nio.NioIoHandler;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.codec.http.websocketx.CloseWebSocketFrame;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketServerHandshakerFactory;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;

/**
 * A Discord that only exists on this computer. It has one bot, called Helper, on one Discord server, where the roles and channels
 * have names. Tests say what happens there.
 */
final class FakeDiscord implements AutoCloseable {
	static final String TOKEN = "MTIz.se-cret.to_ken";
	static final String SERVER = """
			{'id': '9', 'name': 'Our server', 'roles': [{'id': '9', 'name': '@everyone'}, {'id': '31', 'name': 'Staff'}],
			 'channels': [{'id': '5', 'name': 'chat'}, {'id': '6', 'name': 'rules'}], 'threads': []}""";
	static final TestWebsite.Answer DONE = new TestWebsite.Answer(204, "");

	/** One connection of a bot. */
	final class Connection {
		private final Channel channel;
		/** What it asked for when it connected. */
		final String path;
		/** What the bot said, without heartbeats. */
		final Queue<JsonObject> said = new ConcurrentLinkedQueue<>();
		final Queue<JsonElement> heartbeats = new ConcurrentLinkedQueue<>();
		/** How the bot ended it, 0 when it didn't. */
		volatile int closedWith;
		volatile boolean isOver;
		volatile boolean answersHeartbeats = true;

		private Connection(Channel channel, String path) {
			this.channel = channel;
			this.path = path;
		}

		private void hear(JsonObject text) {
			if (text.get("op").getAsInt() != 1) {
				said.add(text);
				return;
			}
			heartbeats.add(text.get("d"));
			if (answersHeartbeats) say(11, "null");
		}

		/** @param d with ' instead of " */
		void say(int op, String d) {
			send("{'op': " + op + ", 'd': " + d + "}");
		}

		void hello(int heartbeatMillis) {
			say(10, "{'heartbeat_interval': " + heartbeatMillis + "}");
		}

		void happen(String event, String d) {
			send("{'op': 0, 's': " + ++events + ", 't': '" + event + "', 'd': " + d + "}");
		}

		private void send(String text) {
			channel.writeAndFlush(new TextWebSocketFrame(text.replace('\'', '"')));
		}

		/** @param servers ids */
		void ready(String... servers) {
			happen("READY", "{'user': {'id': '1', 'username': 'Helper', 'bot': true}, 'session_id': 'session " + ++sessions + "', 'resume_gateway_url': '"
					+ gateway("again") + "', 'application': {'id': '77', 'flags': 0}, 'guilds': "
					+ List.of(servers).stream().map(id -> "{'id': '" + id + "', 'unavailable': true}").toList() + "}");
		}

		void close(int code) {
			channel.writeAndFlush(new CloseWebSocketFrame(code, "")).addListener(ChannelFutureListener.CLOSE);
		}

		/** Like when someone pulls out the cable. */
		void breakDown() {
			channel.close();
		}
	}

	final TestWebsite website = new TestWebsite();
	/** The ones that no test looked at yet. */
	final Queue<Connection> connections = new ConcurrentLinkedQueue<>();
	private final EventLoopGroup threads = new MultiThreadIoEventLoopGroup(1, NioIoHandler.newFactory());
	private final Channel port;
	private int events;
	private int sessions;

	FakeDiscord() throws Exception {
		port = new ServerBootstrap().group(threads).channel(NioServerSocketChannel.class).childHandler(new ChannelInitializer<>() {
			@Override
			protected void initChannel(Channel channel) {
				channel.pipeline().addLast(new HttpServerCodec(), new HttpObjectAggregator(65536), new Door());
			}
		}).bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0)).sync().channel();
		letIn(999, 0);
	}

	/**
	 * Tells bots where to connect.
	 *
	 * @param logins how often they may still log in
	 * @param millis when they may do that again
	 */
	void letIn(int logins, long millis) {
		website.page("/api/gateway/bot", request -> List.of("Bot " + TOKEN).equals(request.headers().get("Authorization"))
				? new TestWebsite.Answer(200, ("{'url': '" + gateway("new") + "', 'shards': 1, 'session_start_limit': {'total': 1000, 'remaining': " + logins
						+ ", 'reset_after': " + millis + ", 'max_concurrency': 1}}").replace('\'', '"'))
				: new TestWebsite.Answer(401, "{\"message\": \"401: Unauthorized\", \"code\": 0}"));
	}

	/** Bots don't get in any more. */
	void refuse(int status, String text) {
		website.page("/api/gateway/bot", _ -> new TestWebsite.Answer(status, text));
	}

	/** How often a bot asked where to connect. */
	long tries() {
		return website.requests.stream().filter(request -> request.path().equals("/api/gateway/bot")).count();
	}

	private String gateway(String path) {
		return "ws://127.0.0.1:" + ((InetSocketAddress) port.localAddress()).getPort() + "/" + path;
	}

	/** Where its website is, like https://discord.com/api/v10. */
	String address() {
		return website.address("/api");
	}

	/** What bots asked the website for, like "POST /channels/5/messages {...}". */
	List<String> asked() {
		return website.requests.stream().filter(request -> !request.path().equals("/api/gateway/bot"))
				.map(request -> (request.method() + " " + request.path().replaceFirst("/api", "") + " " + request.text()).strip()).toList();
	}

	static JsonObject json(String text) {
		return JsonParser.parseString(text.substring(Math.max(0, text.indexOf('{')))).getAsJsonObject();
	}

	private final class Door extends SimpleChannelInboundHandler<Object> {
		private Connection connection;

		@Override
		protected void channelRead0(ChannelHandlerContext context, Object thing) {
			switch (thing) {
				case FullHttpRequest request -> {
					connection = new Connection(context.channel(), request.uri());
					new WebSocketServerHandshakerFactory(gateway(""), null, false).newHandshaker(request).handshake(context.channel(), request)
							.addListener(_ -> connections.add(connection));
				}
				case TextWebSocketFrame frame -> connection.hear(json(frame.text()));
				case CloseWebSocketFrame frame -> {
					connection.closedWith = frame.statusCode();
					context.writeAndFlush(frame.retain()).addListener(ChannelFutureListener.CLOSE);
				}
				default -> {}
			}
		}

		@Override
		public void channelInactive(ChannelHandlerContext context) {
			if (connection != null) connection.isOver = true;
		}

		@Override
		public void exceptionCaught(ChannelHandlerContext context, Throwable error) {
			// The bot broke the connection.
			context.close();
		}
	}

	@Override
	public void close() {
		port.close().syncUninterruptibly();
		threads.shutdownGracefully(0, 1, TimeUnit.SECONDS).syncUninterruptibly();
		website.close();
	}
}
