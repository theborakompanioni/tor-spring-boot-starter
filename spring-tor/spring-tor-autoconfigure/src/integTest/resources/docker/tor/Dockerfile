# A plain Tor client to test "external" mode, i.e. a Tor instance managed outside the application.
# Built from Alpine's tor package to avoid depending on third-party Tor images.
FROM alpine:3.25@sha256:deacde40308b959536d03736c06b3d40e090189155a25fe244ec5c606cf9dc2e

RUN apk add --no-cache tor

COPY torrc /etc/tor/torrc

USER tor

EXPOSE 9050

CMD ["tor", "-f", "/etc/tor/torrc"]
