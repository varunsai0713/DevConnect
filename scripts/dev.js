import { spawn } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import net from 'node:net';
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

const isPortInUse = (port, host = '127.0.0.1') => {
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

const databaseReady = await tryStartDatabase();
const backendPortOccupied = await isPortInUse(8080);

if (!databaseReady) {
  console.warn('\n[!] Notice: PostgreSQL container not running (Docker Desktop is stopped or not found).');
  console.warn('[!] Automatically starting Spring Boot backend with in-memory/file H2 profile so live chat & APIs work immediately!\n');
}

if (backendPortOccupied) {
  console.warn('[i] Notice: Port 8080 is already listening. Reusing existing backend instance on http://localhost:8080.\n');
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
  ...(!backendPortOccupied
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
    ...(processConfig.name === 'backend' ? { env: backendEnv } : {}),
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
