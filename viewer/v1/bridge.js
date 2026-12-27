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
                const message = JSON.parse(data);
                // The rendering module reads the layout's media once, never on inventory refresh.
                if (message.type === 'layout') {
                    const layout = message.layout;
                    window.venueScreenInline = layout?.supportsInlineScreen === true;
                    window.venueScreenAutoplay = layout?.screenAutoplay === true || layout?.mutedScreenAutoplay === true;
                    const media = layout?.layoutObjects?.find(o => o.objectType === 'SEATING_TIERS')?.viewerData;
                    if (media?.hallScene && layout?.sections?.length) layout.sections[0].hallScene = media.hallScene;
                    if (media?.stadiumMedia && media.stands?.length) {
                        media.stands[0].stadiumMedia = {...media.stadiumMedia, playable: layout.supportsStadiumVideo === true};
                    }
                    // A stadium can be general admission alone. The server then sends no stands, so its media
                    // travel with the first section instead, like the choices of a stadium from the builder.
                    if (layout?.sections?.length && (media?.stadiumDesign || media?.stadiumMedia && !media.stands?.length)) {
                        if (media.stadiumDesign) layout.sections[0].stadiumDesign = media.stadiumDesign;
                        if (media.stadiumMedia) layout.sections[0].stadiumMedia = {...media.stadiumMedia, playable: layout.supportsStadiumVideo === true};
                    }
                }
                window.venueView.receive(message);
            } catch {
                window.venueSend({type: 'error'});
            }
        };
        port.start();
        if (pending) window.venueSend(pending);
        pending = null;
    });
})();
