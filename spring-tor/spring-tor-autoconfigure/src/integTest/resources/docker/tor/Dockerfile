# A plain Tor client to test "external" mode, i.e. a Tor instance managed outside the application.
# Built from Alpine's tor package to avoid depending on third-party Tor images.
FROM alpine:3.22

RUN apk add --no-cache tor

COPY torrc /etc/tor/torrc

USER tor

EXPOSE 9050

CMD ["tor", "-f", "/etc/tor/torrc"]
