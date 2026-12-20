import { DatabaseSync } from 'node:sqlite';
import { readFileSync,readdirSync } from 'node:fs';
export function database(path=':memory:') {
  const db=new DatabaseSync(path);
  db.exec('CREATE TABLE IF NOT EXISTS _safeshake_migrations (name TEXT PRIMARY KEY)');
  for (const migration of readdirSync(new URL('./migrations/', import.meta.url)).filter(name => name.endsWith('.sql')).sort()) {
    if (db.prepare('SELECT name FROM _safeshake_migrations WHERE name = ?').get(migration)) continue;
    db.exec('BEGIN');
    try {
      db.exec(readFileSync(new URL('./migrations/' + migration, import.meta.url), 'utf8'));
      db.prepare('INSERT INTO _safeshake_migrations(name) VALUES(?)').run(migration);
      db.exec('COMMIT');
    } catch (error) { db.exec('ROLLBACK'); throw error; }
  }
  return {
    raw:db,
    prepare(sql) {
      const statement=db.prepare(sql);
      return { bind(...values) {
        return {
          async first(){return statement.get(...values) || null;},
          async all(){return {results:statement.all(...values)};},
          async run(){const result=statement.run(...values);return {meta:{changes:Number(result.changes)}};}
        };
      }};
    }
  };
}
export function limiter(limit) {
 const entries=new Map();return {async limit({key}){const now=Date.now();for(const [k,v]of entries)if(v.end<=now)entries.delete(k);let value=entries.get(key);if(!value){value={end:now+60000,count:0};entries.set(key,value);}return {success:++value.count<=limit};}};
}
