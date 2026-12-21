//!/lib-groovy/v4
F5_CONFIG_DIR = '/config'
F5_MAX_CONFIG_BYTES = 3145728
F5_FILES = [
    'bigip_base.conf'      : 'Base network and system configuration: VLANs, self IPs, device service clustering, provisioning',
    'bigip.conf'           : 'Traffic management configuration: virtual servers, pools, profiles, iRules, APM access policies, authentication',
    'bigip_script.conf'    : 'Custom iApps templates',
    'bigip_user.conf'      : 'User accounts, including password hashes',
    'user_alert.conf'      : 'Custom system alerts',
    'profile_base.conf'    : 'Default traffic management, network and system configuration',
    'low_profile_base.conf': 'Default low-level network configuration',
    'cipher.conf'          : 'Default cipher groups and rules',
    'daemon.conf'          : 'Default daemon heartbeat configuration',
    'BigDB.dat'            : 'Database keys that set system behaviour',
    'bigip.license'        : 'System licence, including the registration key',
    'startup'              : 'Custom startup script',
]
F5_PARTITIONED = ['bigip_base.conf', 'bigip.conf']
F5_DEFAULT_FILES = ['bigip_base.conf', 'bigip.conf']
F5_PARTITION_NAME = /[A-Za-z0-9._-]+/
def f5Prop = { String key ->
    def value = hostProps.get(key)
    (value == null || value.toString().trim().isEmpty()) ? null : value.toString().trim()
}
def f5Selected = { String value ->
    def names = (value ?: '').split(',').collect { it.trim() }.findAll { it }.unique()
    if (names.isEmpty()) { return [files: F5_DEFAULT_FILES.collect(), unknown: []] }
    if (names.any { it.equalsIgnoreCase('all') }) {
        return [files: F5_FILES.keySet().toList(), unknown: names.findAll { !it.equalsIgnoreCase('all') && !F5_FILES.containsKey(it) }]
    }
    [files: F5_FILES.keySet().findAll { names.contains(it) }.toList(), unknown: names.findAll { !F5_FILES.containsKey(it) }]
}
def f5WildvalueFor = { String relPath -> relPath.replace('/', '.') }
def f5PathFor = { String wildvalue ->
    if (wildvalue == null) { return null }
    if (F5_FILES.containsKey(wildvalue)) { return wildvalue }
    for (name in F5_PARTITIONED) {
        def prefix = 'partitions.', suffix = '.' + name
        if (wildvalue.startsWith(prefix) && wildvalue.endsWith(suffix) && wildvalue.length() > prefix.length() + suffix.length()) {
            def partition = wildvalue.substring(prefix.length(), wildvalue.length() - suffix.length())
            if (partition ==~ F5_PARTITION_NAME && !(partition ==~ /\.+/)) { return 'partitions/' + partition + '/' + name }
        }
    }
    null
}
def f5Quote = { String value -> "'" + value.replace("'", "'\\''") + "'" }
def f5KeyFile = { ->
    def path = f5Prop('ssh.cert')
    def explicit = path != null
    if (!explicit) {
        if (f5Prop('ssh.pass') != null) { return null }
        path = '~/.ssh/id_rsa'
    }
    if (path.startsWith('~')) { path = System.getProperty('user.home') + path.substring(1) }
    def file = new File(path)
    if (file.isFile()) { return file.path }
    if (explicit) { throw new IllegalStateException('ssh.cert names ' + path + ', which is not a file on this Collector') }
    null
}
F5_CONNECT_TIMEOUT_MS = 15000
F5_EXEC_TIMEOUT_MS = 60000
def f5Exec = { String command ->
    if (binding.hasVariable('f5TestExec')) {
        def r = binding.getVariable('f5TestExec').call(command)
        return [exit: r.exit, bytes: r.bytes ?: (r.out ?: '').toString().getBytes('UTF-8'), err: (r.err ?: '').toString()]
    }
    def host = f5Prop('system.hostname')
    def user = f5Prop('ssh.user')
    if (!user) { throw new IllegalStateException('ssh.user must be set') }
    def port = (f5Prop('ssh.port') ?: '22')
    if (!(port ==~ /\d{1,5}/)) { throw new IllegalStateException('ssh.port is not a port number: ' + port) }
    def loader = Thread.currentThread().contextClassLoader ?: this.class.classLoader
    def jsch = Class.forName('com.jcraft.jsch.JSch', true, loader).getDeclaredConstructor().newInstance()
    def key = f5KeyFile()
    if (key) {
        def passphrase = f5Prop('ssh.cert.pass')
        passphrase ? jsch.addIdentity(key, passphrase) : jsch.addIdentity(key)
    }
    def session = jsch.getSession(user, host, port.toInteger())
    def password = hostProps.get('ssh.pass')
    if (password != null && !password.toString().isEmpty()) { session.setPassword(password.toString()) }
    def config = new Properties()
    config.put('StrictHostKeyChecking', 'no')
    config.put('PreferredAuthentications', 'publickey,keyboard-interactive,password')
    session.setConfig(config)
    session.setTimeout(F5_EXEC_TIMEOUT_MS)
    session.connect(F5_CONNECT_TIMEOUT_MS)
    def channel = null
    try {
        channel = session.openChannel('exec')
        channel.setCommand(command)
        channel.setInputStream(null)
        def err = new ByteArrayOutputStream()
        channel.setErrStream(err)
        def input = channel.getInputStream()
        channel.connect(F5_CONNECT_TIMEOUT_MS)
        def out = new ByteArrayOutputStream()
        def buffer = new byte[65536]
        def deadline = System.currentTimeMillis() + F5_EXEC_TIMEOUT_MS
        while (true) {
            while (input.available() > 0) {
                def n = input.read(buffer, 0, buffer.length)
                if (n < 0) { break }
                out.write(buffer, 0, n)
            }
            if (channel.isClosed() && input.available() <= 0) { break }
            if (System.currentTimeMillis() > deadline) {
                throw new IllegalStateException('remote command did not finish within ' + (F5_EXEC_TIMEOUT_MS / 1000) + ' s')
            }
            Thread.sleep(50)
        }
        return [exit: channel.getExitStatus(), bytes: out.toByteArray(), err: err.toString('UTF-8')]
    } finally {
        if (channel != null) { channel.disconnect() }
        session.disconnect()
    }
}
F5_SHELL_HINT = "set this user's Terminal Access to Advanced Shell (bash): under tmsh the commands do not run"
def f5DiscoveryCommand = { List<String> files ->
    def q = { List<String> names -> names.collect { f5Quote(it) }.join(' ') }
    def partitioned = files.findAll { F5_PARTITIONED.contains(it) }
    def lines = ['cd ' + F5_CONFIG_DIR + ' || exit 3',
                 'for n in ' + q(F5_DEFAULT_FILES) + '; do [ -f "$n" ] && echo "@@PRESENT $n"; done']
    if (files) { lines << 'for n in ' + q(files) + '; do [ -f "$n" ] && echo "@@FILE $n"; done' }
    if (partitioned) {
        lines << 'for n in ' + q(partitioned) + '; do for f in partitions/*/"$n"; do [ -f "$f" ] && echo "@@FILE $f"; done; done'
    }
    lines << 'echo "@@END"'
    lines.join('\n')
}
def f5ParseDiscovery = { String output ->
    def text = (output ?: '').replace('\r\n', '\n')
    if (!text.readLines().contains('@@END')) {
        def said = text.trim().take(200)
        throw new IllegalStateException('the discovery commands did not run: ' + F5_SHELL_HINT + (said ? '. The shell said: ' + said : ''))
    }
    def present = [], files = []
    text.readLines().each { line ->
        if (line.startsWith('@@PRESENT ')) { present << line.substring(10) }
        else if (line.startsWith('@@FILE ')) { files << line.substring(7) }
    }
    [present: present, files: files.unique().sort()]
}
F5_MARKER = '@@F5\n'
def f5CollectCommand = { String relPath -> "printf '@@F5\\n'; cat -- " + f5Quote(F5_CONFIG_DIR + '/' + relPath) }
def f5AfterMarker = { String output ->
    if (output.startsWith(F5_MARKER)) { return output.substring(F5_MARKER.length()) }
    def at = output.indexOf('\n' + F5_MARKER)
    at < 0 ? null : output.substring(at + 1 + F5_MARKER.length())
}
try {
    def selection = f5Selected(f5Prop('f5.configsource.files'))
    if (selection.unknown) {
        System.err.println('f5.configsource.files: not a known file: ' + selection.unknown.join(', ') +
            ' (names are case-sensitive). Known: ' + F5_FILES.keySet().join(', ') +
            ', or all. Nothing discovered, nothing deleted until the list is fixed')
        return 2
    }
    def r = f5Exec(f5DiscoveryCommand(selection.files))
    def text = new String(r.bytes, 'UTF-8')
    if (r.exit == 3 && !text.contains('@@')) {
        System.err.println(F5_CONFIG_DIR + ' does not exist on this host: not a BIG-IP tenant')
        return 2
    }
    def found = f5ParseDiscovery(text)
    def missing = F5_DEFAULT_FILES.findAll { !found.present.contains(it) ||
        (selection.files.contains(it) && !found.files.contains(it)) }
    if (missing) {
        System.err.println(missing.collect { F5_CONFIG_DIR + '/' + it }.join(' and ') +
            ' not found: every BIG-IP has it, so this answer is not trusted; nothing discovered, nothing deleted')
        return 2
    }
    def lines = []
    for (relPath in found.files) {
        def wildvalue = f5WildvalueFor(relPath)
        if (f5PathFor(wildvalue) != relPath) {
            System.err.println('skipped ' + relPath + ': a partition name may hold only A-Z a-z 0-9 . _ -')
            continue
        }
        def parts = relPath.split('/')
        def file = parts[-1]
        def description = F5_FILES[file] + (parts.size() > 1 ? ' (partition ' + parts[1] + ')' : '')
        lines << wildvalue + '##' + relPath + '##' + description
    }
    lines.each { println it }
    return 0
} catch (Exception e) {
    System.err.println('discovery failed: ' + (e.message ?: e.class.name))
    return 2
}
