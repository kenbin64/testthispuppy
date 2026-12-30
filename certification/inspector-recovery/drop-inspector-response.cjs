"use strict";
// Controlled fault injection around the real native WebSocket transport.
// The actual Node Inspector still receives and responds to every command.
const NativeWebSocket = globalThis.WebSocket;
const dropLimit = Number(process.env.TTP_PROBE_DROP_COUNT || "0");
class FaultInjectionWebSocket extends NativeWebSocket {
  // Purpose: Record real outbound Inspector commands and select initial acknowledgements to drop.
  // Arguments: data (string), a CDP request. Return: void.
  send(data) {
    const message = JSON.parse(data);
    this.droppedIds ??= new Set();
    this.enableCount ??= 0;
    if (message.method === "Runtime.enable" && ++this.enableCount <= dropLimit) {
      this.droppedIds.add(message.id);
    }
    process.stderr.write("REQUEST " + message.method + "\n");
    super.send(data);
  }
  // Purpose: Suppress only the selected real acknowledgement, forwarding every other message.
  // Arguments: type (string), listener (function), options (object). Return: void.
  addEventListener(type, listener, options) {
    if (type !== "message") return super.addEventListener(type, listener, options);
    return super.addEventListener(type, event => {
      const message = JSON.parse(event.data);
      if (this.droppedIds?.delete(message.id)) {
        process.stderr.write("DROPPED REAL Runtime.enable ACK " + message.id + "\n");
        return;
      }
      listener.call(this, event);
    }, options);
  }
}
globalThis.WebSocket = FaultInjectionWebSocket;