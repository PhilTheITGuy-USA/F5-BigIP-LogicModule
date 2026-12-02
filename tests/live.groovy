// Runs the assembled scripts against a real OpenSSH server (the `bigip` service in
// docker-compose.yml) through a real JSch, with no test seam for SSH: password login with bash
// (Advanced Shell), a wrong password, a tmsh login shell and a closed port. Started by
// tests/live-run.sh, which puts the JSch named by $JSCH on the classpath.
//
// Run: sh tests/live.sh

def root = new File(System.getenv('F5_MODULE_ROOT') ?: '.')
def t = new F5TestSupport(root)
def note = t.&note
def fixture = { String rel -> new File(root, 'tests/fixtures/config/' + rel).bytes }
println 'JSch under test: ' + (System.getenv('JSCH') ?: '')

def AD = 'F5_BigIP_Configurations.ad.groovy'
def COLLECT = 'F5_BigIP_Configurations.collect.groovy'
def admin = ['system.hostname': 'bigip', 'ssh.user': 'admin', 'ssh.pass': 'adminpw']

def r = t.run(AD, admin)
def wvs = r.out.collect { it.split('##', -1)[0] }.sort()
note('live ad: Advanced Shell user, default selection',
    r.exit == 0 && wvs == ['bigip.conf', 'bigip_base.conf', 'partitions.Tenant_A.bigip.conf', 'partitions.Tenant_B.bigip_base.conf'],
    "exit ${r.exit}\n${r.text}\n${r.err}")

r = t.run(COLLECT, admin, null, 'bigip.conf')
note('live collect: bigip.conf byte for byte', r.exit == 0 && Arrays.equals(r.bytes, fixture('bigip.conf')),
    "exit ${r.exit}, ${r.bytes.length} bytes\n${r.err}")
r = t.run(COLLECT, admin, null, 'user_alert.conf')
note('live collect: CRLF, UTF-8 and no final newline survive SSH', r.exit == 0 && Arrays.equals(r.bytes, fixture('user_alert.conf')),
    "exit ${r.exit}, ${r.bytes.length} bytes\n${r.err}")

def wrong = admin + ['ssh.pass': 'not-the-password']
r = t.run(AD, wrong)
note('live ad: wrong password -> exit 2, nothing printed', r.exit == 2 && r.text.isEmpty(), "exit ${r.exit}\n${r.text}\n${r.err}")
r = t.run(COLLECT, wrong, null, 'bigip.conf')
note('live collect: wrong password -> exit 2, nothing printed', r.exit == 2 && r.bytes.length == 0, "exit ${r.exit}\n${r.err}")

def tmsh = ['system.hostname': 'bigip', 'ssh.user': 'tmshuser', 'ssh.pass': 'tmshpw']
r = t.run(AD, tmsh)
note('live ad: tmsh shell -> exit 2 naming Advanced Shell', r.exit == 2 && r.text.isEmpty() && r.err.contains('Advanced Shell'),
    "exit ${r.exit}\n${r.text}\n${r.err}")
r = t.run(COLLECT, tmsh, null, 'bigip.conf')
note('live collect: tmsh shell -> exit 2 naming Advanced Shell', r.exit == 2 && r.bytes.length == 0 && r.err.contains('Advanced Shell'),
    "exit ${r.exit}\n${r.err}")

def started = System.currentTimeMillis()
r = t.run(AD, admin + ['ssh.port': '2222'])
note('live ad: closed port -> exit 2 within the connect timeout',
    r.exit == 2 && r.text.isEmpty() && System.currentTimeMillis() - started < 20000, "exit ${r.exit}\n${r.err}")

System.exit(t.finish())
