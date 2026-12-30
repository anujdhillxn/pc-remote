"""Loopback-only, synthetic SSH server. No real desktop or forwarding."""
import asyncio
import base64
import hashlib
import sys

import asyncssh

phone = asyncssh.import_public_key('ssh-rsa ' + sys.argv[1])
host_key = asyncssh.generate_private_key('ecdsa-sha2-nistp256')


async def serve(reader, writer):
    headers = await reader.readuntil(b'\r\n\r\n')
    if b'Authorization: Bearer test\r\n' not in headers:
        writer.write(b'HTTP/1.1 401 Unauthorized\r\nContent-Length: 0\r\n\r\n')
    elif headers.startswith(b'GET /proxy/igbot/accounts HTTP/1.1'):
        writer.write(b'HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\n[]')
    elif headers.startswith(b'GET /proxy/air-mouse/mouse HTTP/1.1'):
        key = headers.split(b'Sec-WebSocket-Key: ')[1].split(b'\r\n')[0]
        accept = base64.b64encode(hashlib.sha1(key + b'258EAFA5-E914-47DA-95CA-C5AB0DC85B11').digest())
        writer.write(b'HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n'
                     b'Sec-WebSocket-Accept: ' + accept + b'\r\n\r\n')
        await writer.drain()
        head = await reader.readexactly(2)
        mask = await reader.readexactly(4)
        data = await reader.readexactly(head[1] & 127)
        message = bytes(x ^ mask[i % 4] for i, x in enumerate(data))
        if message == b'move':
            writer.write(b'\x81\x03ack\x88\x02\x03\xe8')
    await writer.drain()
    writer.close()


class Fixture(asyncssh.SSHServer):
    def public_key_auth_supported(self):
        return True

    def validate_public_key(self, username, key):
        return username == 'pc-remote' and key == phone

    def connection_requested(self, host, port, *_):
        return serve if (host, port) == ('127.0.0.1', 8771) else False


async def main():
    async with await asyncssh.create_server(Fixture, '127.0.0.1', 0, server_host_keys=[host_key]) as server:
        print(server.get_port(), host_key.export_public_key().decode().split()[1], flush=True)
        await server.wait_closed()


asyncio.run(main())
