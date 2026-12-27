package dev.scriptjava;

/**
 * A program that does as little as possible like VS Code: it opens the port, sends everyone to https, and stops when someone asks for
 * /stop?<exit code>.
 */
final class FakeVsCode {
	private FakeVsCode() {}

	public static void main(String[] args) throws Exception {
		System.out.println("It starts");
		if (args[0].equals("broken")) {
			System.out.println("[2026-12-27T09:02:35.131Z] error libc is missing\n");
			System.exit(127);
		}
		@SuppressWarnings("resource")
		TestWebsite website = new TestWebsite(Integer.parseInt(args[0]));
		website.page("/healthz", _ -> new TestWebsite.Answer(302, "", "Location", "https://127.0.0.1:" + args[0] + "/healthz"));
		website.page("/stop", request -> {
			System.exit(Integer.parseInt(request.path().split("\\?")[1]));
			return null;
		});
	}
}
