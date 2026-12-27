# A computer running `arcdesk host` for the phone (execution plan 11.5, rung C-10): Xorg with the dummy
# driver, ArcDesk from the repo (mounted at /src), x11vnc, and OpenSSH. Only sshd listens on the
# network; the layout API and the VNC servers listen on the container's 127.0.0.1, so the phone
# reaches them only through its SSH connection, as on a real computer. Built on the Linux test image
# (tests/linux).
ARG BASE=arcdesk-linux-test
FROM ${BASE}
RUN apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends openssh-server \
    && rm -rf /var/lib/apt/lists/* \
    && useradd -m -s /bin/bash arcdesk \
    && mkdir -p /run/sshd /home/arcdesk/.ssh && chown arcdesk:arcdesk /home/arcdesk/.ssh && chmod 700 /home/arcdesk/.ssh
COPY sshd_config /etc/ssh/sshd_config.d/arcdesk.conf
COPY xorg.conf /etc/arcdesk-xorg.conf
COPY start-host.sh host.sh /
EXPOSE 22
CMD ["bash", "/start-host.sh"]
