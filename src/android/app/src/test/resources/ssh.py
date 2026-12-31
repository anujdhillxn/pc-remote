"""Loopback-only, synthetic SSH server whose ports 12345 and 12346 echo. No real desktop or forwarding."""
import asyncio
import sys

import asyncssh

phone = asyncssh.import_public_key('ssh-rsa ' + sys.argv[1])
host_key = asyncssh.generate_private_key('ecdsa-sha2-nistp256')


async def echo(reader, writer):
    while data := await reader.read(1024):
        writer.write(data)
    writer.close()


class Fixture(asyncssh.SSHServer):
    def public_key_auth_supported(self):
        return True

    def validate_public_key(self, username, key):
        return username == 'pc-remote' and key == phone

    def connection_requested(self, host, port, *_):
        return echo if host == '127.0.0.1' and port in (12345, 12346) else False


async def main():
    async with await asyncssh.create_server(Fixture, '127.0.0.1', 0, server_host_keys=[host_key]) as server:
        print(server.get_port(), host_key.export_public_key().decode().split()[1], flush=True)
        await server.wait_closed()


asyncio.run(main())
