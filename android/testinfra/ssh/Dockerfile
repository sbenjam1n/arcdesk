# SSH test server for ArcDesk (execution plan 4.2): OpenSSH with password and public-key login, and
# the VNC test desktop behind it with Xvnc listening on localhost only, so it can be reached only
# through an SSH forward (4.8). Built on the VNC test image (android/testinfra/vnc).
ARG BASE=arcdesk-vnc-test
FROM ${BASE}
RUN apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends openssh-server \
    && rm -rf /var/lib/apt/lists/* \
    && useradd -m -s /bin/bash arcdesk && echo 'arcdesk:arcdesk1' | chpasswd \
    && mkdir -p /run/sshd /home/arcdesk/.ssh && chown arcdesk:arcdesk /home/arcdesk/.ssh && chmod 700 /home/arcdesk/.ssh
COPY sshd_config /etc/ssh/sshd_config.d/arcdesk.conf
COPY start-ssh.sh /start-ssh.sh
EXPOSE 22
CMD ["bash", "/start-ssh.sh"]
