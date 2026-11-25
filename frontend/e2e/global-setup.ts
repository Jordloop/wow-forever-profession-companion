import { execFileSync } from 'node:child_process';
import { resolve } from 'node:path';

const repositoryRoot = resolve(process.cwd(), '..');
const composeProject = `profession-companion-security-${process.pid}`;
const composeArguments = [
  'compose',
  '--project-name',
  composeProject,
  '--env-file',
  '.env.example',
  '-f',
  'compose.security-test.yaml',
];

function runCompose(command: string[]): void {
  execFileSync('docker', [...composeArguments, ...command], {
    cwd: repositoryRoot,
    stdio: 'inherit',
  });
}

export default async function globalSetup(): Promise<() => void> {
  try {
    runCompose(['up', '--detach', '--build', '--wait']);
    runCompose([
      'exec',
      '-T',
      'db',
      'psql',
      '-U',
      'security_test',
      '-d',
      'security_test',
      '-v',
      'ON_ERROR_STOP=1',
      '-c',
      `INSERT INTO catalog_item (canonical_id, name, verification_status)
       VALUES (2770, 'Copper Ore', 'UNVERIFIED'),
              (2840, 'Copper Bar', 'UNVERIFIED'),
              (990000101, 'CP06 Reference Fixture Production Compose', 'UNVERIFIED'),
              (990000102, 'CP06 Reference Fixture Development Proxy', 'UNVERIFIED')
       ON CONFLICT (canonical_id) DO NOTHING`,
    ]);
  } catch (error) {
    runCompose(['down', '--volumes', '--remove-orphans']);
    throw error;
  }

  return () => runCompose(['down', '--volumes', '--remove-orphans']);
}
