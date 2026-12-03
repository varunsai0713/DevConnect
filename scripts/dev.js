import { spawn } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import net from 'node:net';
import http from 'node:http';
import { existsSync, readFileSync } from 'node:fs';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const isWindows = process.platform === 'win32';
const backendEnv = { ...process.env };
const envFile = path.join(root, '.env');

if (existsSync(envFile)) {
  for (const line of readFileSync(envFile, 'utf8').split(/\r?\n/)) {
    const match = line.match(/^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*?)\s*$/);
    if (!match || match[1] in backendEnv) continue;

    const value = match[2].replace(/^(['"])(.*)\1$/, '$2');
    backendEnv[match[1]] = value;
  }
}

const command = (windowsCommand, unixCommand, unixArgs) => ({
  command: isWindows ? 'cmd.exe' : unixCommand,
  args: isWindows ? ['/d', '/s', '/c', windowsCommand] : unixArgs,
});

const tryStartDatabase = () => {
  return new Promise((resolve) => {
    try {
      const dockerCmd = isWindows
        ? { command: 'cmd.exe', args: ['/d', '/s', '/c', 'docker-compose up -d db'] }
        : { command: 'docker-compose', args: ['up', '-d', 'db'] };

      const db = spawn(dockerCmd.command, dockerCmd.args, { cwd: root, stdio: 'ignore' });
      db.on('error', () => resolve(false));
      db.on('exit', (code) => resolve(code === 0));
    } catch {
      resolve(false);
    }
  });
};

const isPortListeningOnHost = (port, host) => {
  return new Promise((resolve) => {
    const socket = net.createConnection({ port, host });
    socket.setTimeout(500);
    socket.on('connect', () => {
      socket.destroy();
      resolve(true);
    });
    socket.on('timeout', () => {
      socket.destroy();
      resolve(false);
    });
    socket.on('error', () => {
      resolve(false);
    });
  });
};

const isPortInUse = async (port) => {
  const [v4, v6] = await Promise.all([
    isPortListeningOnHost(port, '127.0.0.1'),
    isPortListeningOnHost(port, '::1'),
  ]);
  return v4 || v6;
};

const isDevConnectOnPort = (port) => {
  return new Promise((resolve) => {
    const req = http.request(
      {
        hostname: '127.0.0.1',
        port,
        path: '/api/auth/signin',
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        timeout: 1500,
      },
      (res) => {
        const contentType = String(res.headers['content-type'] || '').toLowerCase();
        // DevConnect returns JSON 400/401 on empty POST /api/auth/signin; other services return 403/404 HTML
        resolve((res.statusCode === 400 || res.statusCode === 401) && contentType.includes('application/json'));
      },
    );
    req.on('timeout', () => {
      req.destroy();
      resolve(false);
    });
    req.on('error', () => resolve(false));
    req.write('{}');
    req.end();
  });
};

const findExistingDevConnectPort = async (startPort = 8080, endPort = 8085) => {
  for (let port = startPort; port <= endPort; port += 1) {
    if ((await isPortInUse(port)) && (await isDevConnectOnPort(port))) {
      return port;
    }
  }
  return null;
};

const findFreePort = async (startPort) => {
  for (let port = startPort; port < startPort + 20; port += 1) {
    if (!(await isPortInUse(port))) {
      return port;
    }
  }
  return startPort;
};

const databaseReady = await tryStartDatabase();
let backendPort = 8080;
let reuseExistingBackend = false;

const existingPort = await findExistingDevConnectPort(8080, 8085);
if (existingPort !== null) {
  backendPort = existingPort;
  reuseExistingBackend = true;
  console.warn(`[i] Notice: DevConnect backend is already running on port ${backendPort}. Reusing it.\n`);
} else if (await isPortInUse(8080)) {
  backendPort = await findFreePort(8081);
  console.warn(`[!] Notice: Port 8080 is used by another program on your PC. Starting DevConnect backend on port ${backendPort} instead!\n`);
}

backendEnv.SERVER_PORT = String(backendPort);
const frontendEnv = {
  ...process.env,
  VITE_PROXY_TARGET: `http://127.0.0.1:${backendPort}`,
  VITE_WS_PORT: String(backendPort),
};

if (!databaseReady) {
  console.warn('\n[!] Notice: PostgreSQL container not running (Docker Desktop is stopped or not found).');
  console.warn('[!] Automatically starting Spring Boot backend with H2 profile.\n');
} else {
  console.log('[i] PostgreSQL container is running — connecting Spring Boot backend to PostgreSQL!\n');
}

const backendRunCmd = databaseReady
  ? 'backend\\mvnw.cmd -f backend\\pom.xml spring-boot:run'
  : 'backend\\mvnw.cmd -f backend\\pom.xml spring-boot:run -Dspring-boot.run.arguments=--spring.profiles.active=h2';

const backendUnixArgs = databaseReady
  ? ['./backend/mvnw', '-f', 'backend/pom.xml', 'spring-boot:run']
  : ['./backend/mvnw', '-f', 'backend/pom.xml', 'spring-boot:run', '-Dspring-boot.run.arguments=--spring.profiles.active=h2'];

const processes = [
  {
    name: 'frontend',
    ...command('npm.cmd --prefix frontend run dev', 'npm', ['--prefix', 'frontend', 'run', 'dev']),
  },
  ...(!reuseExistingBackend
    ? [
        {
          name: 'backend',
          ...command(
            backendRunCmd,
            'sh',
            backendUnixArgs,
          ),
        },
      ]
    : []),
];

let shuttingDown = false;
let failure = false;
const children = [];

function stopChildren(signal = 'SIGTERM') {
  if (shuttingDown) return;
  shuttingDown = true;

  for (const child of children) {
    if (!child || child.exitCode !== null || child.signalCode !== null) continue;
    try {
      if (isWindows && child.pid) {
        spawn('taskkill', ['/pid', String(child.pid), '/T', '/F'], { stdio: 'ignore' });
      } else {
        child.kill(signal);
      }
    } catch {
      // Ignore cleanup errors for already-exited processes
    }
  }
}

for (const processConfig of processes) {
  const child = spawn(processConfig.command, processConfig.args, {
    cwd: root,
    stdio: 'inherit',
    env: processConfig.name === 'backend' ? backendEnv : frontendEnv,
  });
  children.push(child);

  child.on('error', (error) => {
    console.error(`Failed to start ${processConfig.name}: ${error.message}`);
    if (processConfig.name === 'frontend') {
      failure = true;
      stopChildren();
    }
  });

  child.on('exit', (code, signal) => {
    if (processConfig.name === 'backend' && (code !== 0 || signal !== null)) {
      if (!shuttingDown) {
        console.warn(`\n[!] Backend stopped (exit code ${code ?? signal}). Check Java/Maven logs above; frontend remains at http://localhost:3000/\n`);
      }
      return;
    }

    if (!shuttingDown) {
      failure = code !== 0 || signal !== null;
      stopChildren();
    }

    if (children.every((proc) => proc.exitCode !== null || proc.signalCode !== null)) {
      process.exitCode = failure ? 1 : 0;
    }
  });
}

process.on('SIGINT', () => stopChildren('SIGINT'));
process.on('SIGTERM', () => stopChildren('SIGTERM'));
