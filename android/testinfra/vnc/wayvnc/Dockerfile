# wayvnc on headless Sway, for ArcDesk's RFB client (execution plan 3.1). Debian trixie: wayvnc 0.9
# (neatvnc 0.9), Sway 1.10 (wlroots 0.18), rendered in software (pixman), no GPU and no X.
# Two outputs, each served by its own wayvnc on its own port (mode B, index 8.4):
#   5901  HEADLESS-1, 1920x1080: a terminal with known text (it writes what is typed to /tmp/typed),
#         a clock, an input-event window (wev, logging to /tmp/wev.log) and a photo-like background
#   5902  HEADLESS-2, 1280x720: a second terminal, on a green background
# With a certificate at /certs (cert.pem, key.pem) both ask for VeNCrypt X509Plain, user "arcdesk"
# and password VNC_PASSWORD (wayvnc has no password without TLS); SECURITY=none turns that off.
FROM debian:trixie-slim
RUN apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
      sway swaybg wayvnc foot grim wl-clipboard wev fonts-dejavu-core netpbm iproute2 procps jq \
    && rm -rf /var/lib/apt/lists/*
ENV XDG_RUNTIME_DIR=/run/user/0 WAYLAND_DISPLAY=wayland-1 LANG=C.UTF-8 \
    WLR_BACKENDS=headless WLR_RENDERER=pixman WLR_HEADLESS_OUTPUTS=2 WLR_LIBINPUT_NO_DEVICES=1
COPY start.sh /start.sh
COPY in-sway /usr/local/bin/in-sway
EXPOSE 5901 5902
CMD ["bash", "/start.sh"]
