package dev.scriptjava;

/** Makes what someone sees who opens a page. */
@FunctionalInterface
public interface WebsiteCallback {
	/**
	 * @return {@code page(...)}, or text, which is shown like it is, or anything that can be JSON, like a record, a list or a
	 *         map. Null says that there's nothing here
	 */
	Object show(WebVisit visit) throws Exception;
}
