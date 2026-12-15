package dev.arcdesk.spike.ssh

fun newLib(name: String): SshLib = Class.forName(
    when (name) { "sshj" -> "dev.arcdesk.spike.ssh.SshjLib"; "mina" -> "dev.arcdesk.spike.ssh.MinaLib"; else -> error(name) }
).getDeclaredConstructor().newInstance() as SshLib
