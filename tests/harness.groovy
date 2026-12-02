// Runs the preamble's pure functions directly and the assembled scripts in dist/scripts/, and
// asserts what LogicMonitor would receive. The scripts' one transport seam is the f5TestExec
// binding variable: here it runs the scripts' real remote commands on the local shell, where
// docker-compose.yml mounts tests/fixtures/config at /config. So the remote commands, the parsing
// and the output are all the shipped code; only SSH is not (tests/live.groovy covers that).
//
// Run: docker compose -f tests/docker-compose.yml run --rm tests
// Each check prints PASS or FAILED with its name; the exit status is 1 on any failure.

def root = new File(System.getenv('F5_MODULE_ROOT') ?: '.')
def t = new F5TestSupport(root)
def note = t.&note
def lib = t.lib()

// --- file selection: f5.configsource.files -----------------------------------------------------
def DEFAULT = ['bigip_base.conf', 'bigip.conf']
def ALL12 = ['bigip_base.conf', 'bigip.conf', 'bigip_script.conf', 'bigip_user.conf', 'user_alert.conf',
             'profile_base.conf', 'low_profile_base.conf', 'cipher.conf', 'daemon.conf', 'BigDB.dat',
             'bigip.license', 'startup']
note('F5_FILES holds the 12 files in the documented order', lib.F5_FILES?.keySet()?.toList() == ALL12, "${lib.F5_FILES}")
note('F5_PARTITIONED is bigip_base.conf and bigip.conf', lib.F5_PARTITIONED == DEFAULT, "${lib.F5_PARTITIONED}")
note('F5_MAX_CONFIG_BYTES is 3 MiB', lib.F5_MAX_CONFIG_BYTES == 3145728, "${lib.F5_MAX_CONFIG_BYTES}")
def sel = { v -> lib.f5Selected?.call(v) }
note('unset selects the default pair', sel(null)?.files == DEFAULT, "${sel(null)}")
note('blank selects the default pair', sel('  ')?.files == DEFAULT, "${sel('  ')}")
def messy = sel(' bigip.conf , ,BigDB.dat,bigip.conf')
note('names are trimmed, empties and duplicates dropped, F5_FILES order kept',
    messy?.files == ['bigip.conf', 'BigDB.dat'] && messy?.unknown == [], "${messy}")
note('ALL (any case) selects all 12', sel('ALL')?.files == ALL12 && sel('all')?.files == ALL12, "${sel('ALL')}")
def wrong = sel('bigip.conf,BIGIP.CONF,nope')
note('file names match exactly; others are reported as unknown',
    wrong?.files == ['bigip.conf'] && wrong?.unknown == ['BIGIP.CONF', 'nope'], "${wrong}")
note('only unknown names select nothing', sel('nope')?.files == [] && sel('nope')?.unknown == ['nope'], "${sel('nope')}")

// --- instance identity: wildvalue <-> path under /config ---------------------------------------
def wv = { p -> lib.f5WildvalueFor?.call(p) }
def path = { w -> lib.f5PathFor?.call(w) }
note('a partition path becomes a dotted wildvalue', wv('partitions/Tenant_A/bigip.conf') == 'partitions.Tenant_A.bigip.conf', "${wv('partitions/Tenant_A/bigip.conf')}")
note('a top-level file is its own wildvalue', wv('bigip.license') == 'bigip.license', "${wv('bigip.license')}")
note('a dotted partition name decodes back to its path',
    path('partitions.Tenant.A.bigip_base.conf') == 'partitions/Tenant.A/bigip_base.conf', "${path('partitions.Tenant.A.bigip_base.conf')}")
ALL12.each { n -> note("wildvalue ${n} decodes to itself", path(n) == n, "${path(n)}") }
note('every partition wildvalue round-trips',
    ['partitions/Common_2/bigip.conf', 'partitions/a-b.c/bigip_base.conf'].every { path(wv(it)) == it })
[null, '', 'passwd', 'partitions..bigip.conf', 'partitions.x.bigip.license', 'bigip.conf;reboot',
 'partitions.a b.bigip.conf', '..bigip.conf', 'partitions.x/../y.bigip.conf', 'partitions.$(id).bigip.conf',
 "partitions.x'.bigip.conf", 'Bigip.conf', 'partitions....bigip.conf', 'partitions.....bigip_base.conf'].each { w ->
    note("wildvalue ${w == null ? 'null' : "'" + w + "'"} is refused", path(w) == null, "${path(w)}")
}

// --- Active Discovery -------------------------------------------------------------------------
// The real remote command on the local shell, against tests/fixtures/config mounted at /config.
def shell = { String command ->
    def proc = new ProcessBuilder('sh', '-c', command).start()
    def out = new ByteArrayOutputStream(), err = new ByteArrayOutputStream()
    proc.consumeProcessOutput(out, err)
    def exit = proc.waitFor()
    [exit: exit, bytes: out.toByteArray(), err: err.toString('UTF-8')]
}
def canned = { int exit, String out, String err = '' -> { String command -> [exit: exit, out: out, err: err] } }
def failing = { String command -> throw new IllegalStateException('Auth fail for methods publickey,password') }
def AD = 'F5_BigIP_Configurations.ad.groovy'
def creds = ['system.hostname': 'bigip-a', 'ssh.user': 'admin', 'ssh.pass': 'standin']
def ad = { Map extra = [:], Closure exec = shell -> t.run(AD, creds + extra, exec) }
def lines = { r -> r.out.collect { it.split('##', -1) } }
def wvs = { r -> lines(r).collect { it[0] }.sort() }

def r = ad()
note('ad: default selection finds both files and the partition copies, exit 0',
    r.exit == 0 && wvs(r) == ['bigip.conf', 'bigip_base.conf', 'partitions.Tenant_A.bigip.conf', 'partitions.Tenant_B.bigip_base.conf'],
    "exit ${r.exit}\n${r.text}\n${r.err}")
note('ad: each line is wildvalue##path##description',
    lines(r).every { it.size() == 3 && it[1] && it[2] } &&
    lines(r).find { it[0] == 'partitions.Tenant_A.bigip.conf' }?.with { it[1] == 'partitions/Tenant_A/bigip.conf' && it[2].endsWith('(partition Tenant_A)') },
    r.text)
note('ad: a partition name outside [A-Za-z0-9._-] is skipped and named on stderr',
    !r.text.contains('bad name') && r.err.contains('partitions/bad name/bigip.conf'), r.err)

r = ad(['f5.configsource.files': 'all'])
note('ad: all adds bigip_user.conf, BigDB.dat and user_alert.conf; startup (absent) is not listed',
    r.exit == 0 && wvs(r) == ['BigDB.dat', 'bigip.conf', 'bigip_base.conf', 'bigip_user.conf',
                               'partitions.Tenant_A.bigip.conf', 'partitions.Tenant_B.bigip_base.conf', 'user_alert.conf'], "${wvs(r)}\n${r.err}")

r = ad(['f5.configsource.files': 'bigip_user.conf'])
note('ad: bigip_user.conf alone lists only it, no partition copies', r.exit == 0 && wvs(r) == ['bigip_user.conf'], "${wvs(r)}\n${r.err}")

// The always-there files are tested twice (@@PRESENT, then @@FILE); a save between the two must
// not read as bigip.conf being gone.
r = ad([:], canned(0, '@@PRESENT bigip_base.conf\n@@PRESENT bigip.conf\n@@FILE bigip_base.conf\n@@END\n'))
note('ad: a selected bigip.conf seen as present but not listed -> exit 2, nothing printed',
    r.exit == 2 && r.text.isEmpty() && r.err.contains('/config/bigip.conf'), "exit ${r.exit}\n${r.text}\n${r.err}")

// A misspelt name would otherwise read as deselecting that file and delete its history.
r = ad(['f5.configsource.files': 'bigip.conf,bigip_base.cnf'])
note('ad: an unknown name -> exit 2 naming it, nothing printed (a typo must not delete history)',
    r.exit == 2 && r.text.isEmpty() && r.err.contains('bigip_base.cnf'), "exit ${r.exit}\n${r.text}\n${r.err}")
r = ad(['f5.configsource.files': 'bigip.conf,BIGIP_BASE.CONF'])
note('ad: a wrong-case name -> exit 2, nothing printed', r.exit == 2 && r.text.isEmpty() && r.err.contains('BIGIP_BASE.CONF'),
    "exit ${r.exit}\n${r.text}\n${r.err}")

r = ad(['f5.configsource.files': 'nope'])
note('ad: only unknown names -> exit 2, nothing printed', r.exit == 2 && r.text.isEmpty() && r.err.contains('nope'), "exit ${r.exit}\n${r.text}\n${r.err}")

r = ad([:], canned(0, '@@PRESENT bigip_base.conf\n@@FILE bigip_base.conf\n@@END\n'))
note('ad: bigip.conf missing at the top level -> exit 2 naming it, nothing printed',
    r.exit == 2 && r.text.isEmpty() && r.err.contains('/config/bigip.conf'), "exit ${r.exit}\n${r.text}\n${r.err}")
r = ad(['f5.configsource.files': 'bigip_user.conf'], canned(0, '@@PRESENT bigip.conf\n@@FILE bigip_user.conf\n@@END\n'))
note('ad: bigip_base.conf missing -> exit 2 even when it is not selected',
    r.exit == 2 && r.text.isEmpty() && r.err.contains('/config/bigip_base.conf'), "exit ${r.exit}\n${r.text}\n${r.err}")

r = ad([:], canned(3, ''))
note('ad: no /config -> exit 2, not a BIG-IP tenant', r.exit == 2 && r.text.isEmpty() && r.err.contains('not a BIG-IP'), "exit ${r.exit}\n${r.err}")

r = ad([:], canned(0, 'Syntax Error: "cd" unknown property\n'))
note('ad: a tmsh login shell -> exit 2 naming Advanced Shell, nothing printed',
    r.exit == 2 && r.text.isEmpty() && r.err.contains('Advanced Shell'), "exit ${r.exit}\n${r.text}\n${r.err}")

r = ad([:], failing)
note('ad: an SSH failure -> exit 2 with the reason, nothing printed',
    r.exit == 2 && r.text.isEmpty() && r.err.contains('Auth fail'), "exit ${r.exit}\n${r.text}\n${r.err}")

// --- Collection -------------------------------------------------------------------------------
def COLLECT = 'F5_BigIP_Configurations.collect.groovy'
def fixture = { String rel -> new File(root, 'tests/fixtures/config/' + rel).bytes }
def calls = 0
def counting = { String command -> calls++; shell(command) }
def collect = { String wildvalue, Closure exec = shell, Map extra = [:] -> t.run(COLLECT, creds + extra, exec, wildvalue) }

r = collect('bigip.conf')
note('collect: bigip.conf is printed byte for byte, exit 0',
    r.exit == 0 && Arrays.equals(r.bytes, fixture('bigip.conf')), "exit ${r.exit}, ${r.bytes.length} bytes\n${r.err}")
r = collect('user_alert.conf')
note('collect: a file not selected by default still collects when its instance exists; UTF-8, CRLF and no final newline kept',
    r.exit == 0 && Arrays.equals(r.bytes, fixture('user_alert.conf')), "exit ${r.exit}, ${r.bytes.length} bytes vs ${fixture('user_alert.conf').length}\n${r.err}")
r = collect('partitions.Tenant_A.bigip.conf')
note('collect: a partition copy is read from partitions/<name>/',
    r.exit == 0 && Arrays.equals(r.bytes, fixture('partitions/Tenant_A/bigip.conf')), "exit ${r.exit}\n${r.err}")
def first = collect('bigip_base.conf').bytes, second = collect('bigip_base.conf').bytes
note('collect: an unchanged file reads identically twice (no false change)', Arrays.equals(first, second))

calls = 0
r = collect('bigip.conf;reboot', counting)
note('collect: a wildvalue that is not an allowed file -> exit 2, nothing run, nothing printed',
    r.exit == 2 && calls == 0 && r.bytes.length == 0, "exit ${r.exit}, ${calls} calls\n${r.err}")
r = collect('startup')
note('collect: a missing file -> exit 2 naming it, nothing printed',
    r.exit == 2 && r.bytes.length == 0 && r.err.contains('/config/startup'), "exit ${r.exit}\n${r.text}\n${r.err}")
// The collection command prints the line @@F5 before the file; the file is what follows it.
def MARK = '@@F5\n'
r = collect('bigip.conf', canned(0, MARK))
note('collect: an empty file -> exit 2 (empty), nothing printed',
    r.exit == 2 && r.bytes.length == 0 && r.err.contains('empty'), "exit ${r.exit}\n${r.err}")
def big = { String command -> [exit: 0, bytes: (MARK + ('x' * 3145729)).getBytes('UTF-8'), err: ''] }
r = collect('bigip.conf', big)
note('collect: over 3 MiB -> exit 2 naming the size and the limit, nothing printed',
    r.exit == 2 && r.bytes.length == 0 && r.err.contains('3145729') && r.err.contains('3 MiB'), "exit ${r.exit}\n${r.err}")
def atLimit = { String command -> [exit: 0, bytes: (MARK + ('x' * 3145728)).getBytes('UTF-8'), err: ''] }
r = collect('bigip.conf', atLimit)
note('collect: exactly 3 MiB (after the marker) is collected', r.exit == 0 && r.bytes.length == 3145728, "exit ${r.exit}\n${r.err}")
r = collect('bigip.conf', canned(1, 'Syntax Error: "cat" unknown property\n'))
note('collect: a tmsh login shell -> exit 2 naming Advanced Shell, nothing printed',
    r.exit == 2 && r.bytes.length == 0 && r.err.contains('Advanced Shell'), "exit ${r.exit}\n${r.err}")
r = collect('bigip.conf', canned(0, 'Syntax Error: "printf" unknown property\n'))
note('collect: a tmsh login shell that exits 0 -> exit 2 naming Advanced Shell, nothing stored',
    r.exit == 2 && r.bytes.length == 0 && r.err.contains('Advanced Shell'), "exit ${r.exit}\n${r.text}\n${r.err}")
r = collect('bigip.conf', canned(0, 'Welcome to bigip-a\n' + MARK + 'ltm pool /Common/p { }\n@@F5\n'))
note('collect: login-script output before the marker is dropped; a later @@F5 line in the file is kept',
    r.exit == 0 && r.text == 'ltm pool /Common/p { }\n@@F5\n', "exit ${r.exit}\n[${r.text}]\n${r.err}")
r = collect('bigip.conf', failing)
note('collect: an SSH failure -> exit 2 with the reason, nothing printed',
    r.exit == 2 && r.bytes.length == 0 && r.err.contains('Auth fail'), "exit ${r.exit}\n${r.err}")

System.exit(t.finish())
