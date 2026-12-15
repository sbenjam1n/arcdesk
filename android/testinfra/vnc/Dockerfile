# VNC test servers for ArcDesk's RFB client (execution plan 3.1). One image, three servers:
#   SERVER=xvnc         TigerVNC Xvnc (multi-screen; SetDesktopSize allowed; detects window copies)
#   SERVER=x11vnc       x11vnc (libvncserver) on Xvfb; the one that sends Zlib
#   SERVER=x0vncserver  TigerVNC's scraping server on Xvfb
# The desktop is fixed: an xterm with known text (it writes what is typed to /tmp/typed), xclock, xeyes,
# and a photo-like cloud image (for JPEG).
FROM debian:bookworm-slim
RUN apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
      tigervnc-standalone-server tigervnc-scraping-server tigervnc-tools x11vnc xvfb \
      xterm x11-apps x11-utils x11-xserver-utils xdotool xinput xclip fonts-dejavu-core netpbm iproute2 \
    && rm -rf /var/lib/apt/lists/*
ENV DISPLAY=:1
COPY start.sh /start.sh
COPY slideshow.sh /usr/local/bin/slideshow
EXPOSE 5901
CMD ["bash", "/start.sh"]
