// The Android host transfers one MessagePort to the isolated top-level viewer.
// The module can finish loading before or after onPageFinished.
(() => {
    let port, pending;
    window.venueSend = message => {
        if (port) port.postMessage(JSON.stringify(message));
        else if (message.type === 'ready' || message.type === 'error') pending = message;
    };
    window.addEventListener('message', function connect(event) {
        if (port || event.data !== 'venue-port-v1' || event.ports?.length !== 1) return;
        window.removeEventListener('message', connect);
        port = event.ports[0];
        port.onmessage = ({data}) => {
            try {
                window.venueView.receive(JSON.parse(data));
            } catch {
                window.venueSend({type: 'error'});
            }
        };
        port.start();
        if (pending) window.venueSend(pending);
        pending = null;
    });
})();
