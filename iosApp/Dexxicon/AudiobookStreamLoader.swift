import AVFoundation
import Foundation
import SharedKit
import UniformTypeIdentifiers

/// Attaches an `Authorization` header to an `AVPlayer` stream — issue #114. Readium's own
/// `EpubReaderViewController`/`PdfReaderViewController` get this "for free" via
/// `DefaultHTTPClient(additionalHeaders:)`, but `AVAssetResourceLoaderDelegate` is the real,
/// documented mechanism for `AVURLAsset`: the older `AVURLAssetHTTPHeaderFieldsKey` init option
/// still works in practice but is explicitly **not** a supported/documented API. The catch —
/// confirmed against real guidance, not assumed — is that the delegate only fires for a
/// *custom* URL scheme; a plain `http(s)` URL never reaches it at all. So this rewrites the
/// scheme to [scheme] on the way in and restores the real `https` scheme on the way out, for
/// every request AVFoundation makes as it buffers/seeks through the file.
///
/// Forwards each `AVAssetResourceLoadingRequest` as a real ranged `URLSession` request (a
/// `Range: bytes=...` header built from `dataRequest.requestedOffset`/`.requestedLength`),
/// fills in `contentInformationRequest` from the response headers (content type via
/// `UTType(mimeType:)`, length from `Content-Range` when present, else `Content-Length`), and
/// streams received chunks straight into `dataRequest.respond(with:)` as they arrive — the
/// same progressive-buffering shape a real HTTP audio player needs, not a full-file download
/// first.
final class AudiobookStreamLoader: NSObject, AVAssetResourceLoaderDelegate, URLSessionDataDelegate {
    static let scheme = "dexxicon-stream"
    /// issue #337 — a plain-HTTP server's stream (a LAN server without TLS). Its own scheme so
    /// [realURL] can put `http` back: it used to force `https`, so such a server could never
    /// stream an audiobook on iOS at all.
    static let plainScheme = "dexxicon-stream-http"

    /// The URL to hand to `AVURLAsset` — same host/path/query as [remoteURL], scheme swapped
    /// so `AVAssetResourceLoader` actually calls this delegate.
    static func loaderURL(for remoteURL: URL) -> URL {
        var components = URLComponents(url: remoteURL, resolvingAgainstBaseURL: false)!
        components.scheme = remoteURL.scheme?.lowercased() == "http" ? plainScheme : scheme
        return components.url ?? remoteURL
    }

    /// The header in use; replaced when the server refuses it (issue #352). Only touched on
    /// [callbackQueue] once loading has started.
    private var authHeader: String?
    /// Loading requests that have already been retried with a renewed header.
    private var retried: Set<ObjectIdentifier> = []
    /// Both `AVAssetResourceLoaderDelegate` callbacks (registered against this queue in
    /// [attach]) and `URLSessionDataDelegate` callbacks (via `operationQueue.underlyingQueue`
    /// below) run serialized on this one queue — `requestsByTaskId` is mutated from both, and
    /// a plain `Dictionary` isn't safe to mutate from two independent queues at once.
    private let callbackQueue = DispatchQueue(label: "audiobook-stream-loader")
    private lazy var session: URLSession = {
        let operationQueue = OperationQueue()
        operationQueue.underlyingQueue = callbackQueue
        return URLSession(configuration: .default, delegate: self, delegateQueue: operationQueue)
    }()
    private var requestsByTaskId: [Int: AVAssetResourceLoadingRequest] = [:]

    init(authHeader: String?) {
        self.authHeader = authHeader
    }

    /// Registers this loader against [asset] on the same serial queue its own `URLSession`
    /// delegate callbacks run on — see [callbackQueue]'s own doc comment for why that matters.
    func attach(to asset: AVURLAsset) {
        asset.resourceLoader.setDelegate(self, queue: callbackQueue)
    }

    private func realURL(from loaderURL: URL) -> URL? {
        var components = URLComponents(url: loaderURL, resolvingAgainstBaseURL: false)
        components?.scheme = loaderURL.scheme == Self.plainScheme ? "http" : "https"
        return components?.url
    }

    // MARK: AVAssetResourceLoaderDelegate

    func resourceLoader(
        _ resourceLoader: AVAssetResourceLoader,
        shouldWaitForLoadingOfRequestedResource loadingRequest: AVAssetResourceLoadingRequest
    ) -> Bool {
        guard let loaderURL = loadingRequest.request.url, let url = realURL(from: loaderURL) else {
            return false
        }

        start(loadingRequest, url: url)
        return true
    }

    private func start(_ loadingRequest: AVAssetResourceLoadingRequest, url: URL) {
        var request = URLRequest(url: url)
        if let authHeader { request.setValue(authHeader, forHTTPHeaderField: "Authorization") }
        if let dataRequest = loadingRequest.dataRequest {
            let start = dataRequest.requestedOffset
            let length = Int64(dataRequest.requestedLength)
            // A negative/zero length is AVFoundation asking for "everything from start" —
            // no Range header at all lets the server answer with the full remaining body.
            if length > 0 {
                request.setValue("bytes=\(start)-\(start + length - 1)", forHTTPHeaderField: "Range")
            } else if start > 0 {
                request.setValue("bytes=\(start)-", forHTTPHeaderField: "Range")
            }
        }

        let task = session.dataTask(with: request)
        requestsByTaskId[task.taskIdentifier] = loadingRequest
        task.resume()
    }

    /// issue #352 — a stream outlives its sign-in token: on a 401, ask for a renewed header and
    /// send the same range again, once.
    private func retry(_ loadingRequest: AVAssetResourceLoadingRequest, url: URL) {
        retried.insert(ObjectIdentifier(loadingRequest))
        MainViewControllerKt.audioAuthHeader(url: url.absoluteString, rejected: authHeader ?? "") { [weak self] header in
            guard let self else { return }
            self.callbackQueue.async {
                guard !loadingRequest.isCancelled else { return }
                if let header { self.authHeader = header }
                self.start(loadingRequest, url: url)
            }
        }
    }

    func resourceLoader(
        _ resourceLoader: AVAssetResourceLoader,
        didCancel loadingRequest: AVAssetResourceLoadingRequest
    ) {
        // The task's own didComplete callback (with a cancellation error) does the actual
        // bookkeeping cleanup — nothing else to do here.
    }

    // MARK: URLSessionDataDelegate

    func urlSession(
        _ session: URLSession,
        dataTask: URLSessionDataTask,
        didReceive response: URLResponse,
        completionHandler: @escaping (URLSession.ResponseDisposition) -> Void
    ) {
        if let loadingRequest = requestsByTaskId[dataTask.taskIdentifier],
           (response as? HTTPURLResponse)?.statusCode == 401,
           !retried.contains(ObjectIdentifier(loadingRequest)),
           let url = dataTask.originalRequest?.url {
            // Forget this task first, so its cancellation doesn't fail the loading request.
            requestsByTaskId[dataTask.taskIdentifier] = nil
            completionHandler(.cancel)
            retry(loadingRequest, url: url)
            return
        }
        guard
            let loadingRequest = requestsByTaskId[dataTask.taskIdentifier],
            let http = response as? HTTPURLResponse,
            (200..<300).contains(http.statusCode)
        else {
            completionHandler(.cancel)
            return
        }

        if let info = loadingRequest.contentInformationRequest {
            info.isByteRangeAccessSupported = http.statusCode == 206
                || http.value(forHTTPHeaderField: "Accept-Ranges") == "bytes"
            info.contentType = http.mimeType.flatMap { UTType(mimeType: $0)?.identifier } ?? UTType.audio.identifier
            if let contentRange = http.value(forHTTPHeaderField: "Content-Range"),
               let totalString = contentRange.split(separator: "/").last,
               let total = Int64(totalString) {
                info.contentLength = total
            } else {
                info.contentLength = http.expectedContentLength
            }
        }

        completionHandler(.allow)
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
        requestsByTaskId[dataTask.taskIdentifier]?.dataRequest?.respond(with: data)
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        guard let loadingRequest = requestsByTaskId.removeValue(forKey: task.taskIdentifier) else { return }
        if let error {
            loadingRequest.finishLoading(with: error)
        } else {
            loadingRequest.finishLoading()
        }
    }
}
