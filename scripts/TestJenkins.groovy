// Local Scripted Pipeline regression. Only bind steps available on the NAS.
// No shell, SCM or credentials are actually invoked.
def runCase(Map inputs, boolean hasScm) {
    def stages = []
    def credentials = []
    def checkouts = []
    def commands = []
    def config = new Binding([env: [BUILD_NUMBER: '42'], currentBuild: [:], params: inputs])
    if (hasScm) config.setVariable('scm', 'configured-scm')
    config.setVariable('checkout', { src -> checkouts.add(src) })
    config.setVariable('git', { options -> checkouts.add(options) })
    config.setVariable('file', { options -> options })
    config.setVariable('deleteDir', { -> })
    def settings = []
    config.setVariable('withEnv', { options, fn -> settings.addAll(options.collect { it.toString() }); fn() })
    ['timeout', 'retry'].each { key ->
        config.setVariable(key, { options, fn -> fn() })
    }
    config.setVariable('node', { fn -> fn() })
    config.setVariable('stage', { label, fn -> stages.add(label); fn() })
    config.setVariable('withCredentials', { entries, fn -> credentials.addAll(entries); fn() })
    config.setVariable('sh', { cmd -> commands.add(cmd); '0123456789ab' })
    config.setVariable('error', { msg -> throw new IllegalArgumentException(msg) })
    new GroovyShell(config).evaluate(new File('Jenkinsfile'))

    def action = inputs.ACTION ?: 'verify'
    assert settings.findAll { it.startsWith('NAS_DATA_PATH=') } ==
        (action == 'verify' ? [] : ['NAS_DATA_PATH=' + (inputs.NAS_DATA_PATH ?: '').trim()])
    for (key in ['PUID', 'PGID']) {
        assert settings.findAll { it.startsWith(key + '=') } ==
            (action == 'verify' ? [] : [key + '=' + (inputs[key] ?: '').trim()])
    }
    assert checkouts.size() == 1
    if (hasScm && !inputs.GIT_CREDENTIALS_ID) {
        assert checkouts.first() == 'configured-scm'
    } else {
        assert checkouts.first().branch == 'main'
        assert checkouts.first().url == 'git@github.com:beishan/morething.git'
        assert checkouts.first().credentialsId == inputs.GIT_CREDENTIALS_ID
    }
    assert credentials*.credentialsId == (action == 'verify' ? [] : ['morething-production-env'])
    assert stages.contains('Isolated startup') == (action != 'rollback')
    assert stages.contains('Deploy and check') == (action == 'deploy')
    assert stages.contains('Restore and check') == (action == 'rollback')
    assert commands.any { it.toString().contains('scripts/deploy.sh "$RELEASE_ACTION"') } == (action != 'verify')
}

runCase([:], false)
for (action in ['verify', 'deploy', 'rollback']) {
    runCase([ACTION: action, PUID: ' 1026 ', PGID: '100'], true)
    runCase([ACTION: action, NAS_DATA_PATH: ' /volume2/我的资料/More Thing '], false)
    runCase([ACTION: action], false)
    runCase([ACTION: action], true)
    runCase([ACTION: action, GIT_CREDENTIALS_ID: 'example-ssh'], false)
}
println 'Jenkins scripted pipeline checks passed'
