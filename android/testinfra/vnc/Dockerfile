# VNC test server for ArcDesk's RFB client (execution plan 3.1): TigerVNC Xvnc with a known desktop.
# Multi-screen layouts are allowed (AcceptSetDesktopSize), so the client can request e.g. 3 monitors.
FROM debian:bookworm-slim
RUN apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
      tigervnc-standalone-server tigervnc-tools xterm x11-apps x11-xserver-utils fonts-dejavu-core netpbm \
    && rm -rf /var/lib/apt/lists/*
COPY start.sh /start.sh
EXPOSE 5901
CMD ["bash", "/start.sh"]
