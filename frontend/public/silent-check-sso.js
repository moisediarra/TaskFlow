// Hands the result of the silent single-sign-on check back to the app that opened this frame, and to
// nobody else: the target origin is this page's own.
parent.postMessage(location.href, location.origin)
