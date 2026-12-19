interface PendingLookup<T> {
  controller: AbortController;
  promise: Promise<T>;
  subscribers: number;
}

/** Share identical work while each caller retains its own cancellation lifetime. */
export class SharedLookup<T> {
  private readonly pending = new Map<string, PendingLookup<T>>();

  constructor(private readonly load: (uri: string, signal: AbortSignal) => Promise<T>) {}

  run(uri: string, signal?: AbortSignal): Promise<T> {
    if (signal?.aborted) return Promise.reject(signal.reason);
    let request = this.pending.get(uri);
    if (!request) {
      const controller = new AbortController();
      const promise = this.load(uri, controller.signal).finally(() => {
        if (this.pending.get(uri)?.controller === controller) this.pending.delete(uri);
      });
      request = { controller, promise, subscribers: 0 };
      this.pending.set(uri, request);
    }

    request.subscribers++;
    if (!signal) return request.promise;
    return new Promise<T>((resolve, reject) => {
      const abort = () => {
        if (--request.subscribers === 0 && this.pending.get(uri) === request) {
          this.pending.delete(uri);
          request.controller.abort();
        }
        reject(signal.reason);
      };
      signal.addEventListener("abort", abort, { once: true });
      request.promise.then(resolve, reject).finally(() => signal.removeEventListener("abort", abort));
    });
  }
}
