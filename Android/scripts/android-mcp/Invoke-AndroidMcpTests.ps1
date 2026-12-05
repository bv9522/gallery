#requires -Version 5.1
[CmdletBinding(DefaultParameterSetName='List')]
param(
    [Parameter(Mandatory, ParameterSetName='Chunk')][ValidatePattern('^(0?[0-9]|1[01])$')][string]$Chunk,
    [Parameter(Mandatory, ParameterSetName='Test')][ValidateNotNullOrEmpty()][string[]]$TestId,
    [Parameter(Mandatory, ParameterSetName='All')][switch]$All,
    [Parameter(ParameterSetName='List')][switch]$List,
    [ValidateSet('All','PC','Device')][string]$Tier = 'All',
    [switch]$DryRun,
    [switch]$IncludeSupplementary,
    [switch]$PendingDevice,
    [string]$OutputDirectory,
    [ValidatePattern('^[a-zA-Z0-9_.:\[\]-]+$')][string]$DeviceSerial,
    [switch]$AllowIncomplete,
    [switch]$CopySummary,
    [string[]]$PriorRunDirectory,
    [switch]$AggregateOnly
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$androidRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
$gradleRoot = Join-Path $androidRoot 'src'
$variant = 'shizukuDebug'
$appId = 'com.google.aiedge.gallery.shizuku'
$component = "$appId.test/androidx.test.runner.AndroidJUnitRunner"
$pcTask = ':app:testShizukuDebugUnitTest'
$deviceTasks = @(':app:assembleShizukuDebug', ':app:assembleShizukuDebugAndroidTest')
$gradleOptions = @('--console=plain', '--no-configuration-cache')
$evidenceErrors = [Collections.Generic.List[string]]::new()
$runnerErrors = [Collections.Generic.List[string]]::new()
$commands = [Collections.Generic.List[object]]::new()
$checks = [Collections.Generic.List[string]]::new()
$apks = [Collections.Generic.List[object]]::new()
$device = $null

function Import-Manifest {
    $m = Get-Content -LiteralPath (Join-Path $PSScriptRoot 'test-manifest.json') -Encoding UTF8 -Raw | ConvertFrom-Json
    if ($m.schemaVersion -ne 1 -or $m.profiles.PC.gradleTask -cne $pcTask -or
        $m.profiles.Device.gradleTask -cne ($deviceTasks -join ' ')) { throw 'Unsupported manifest schema or execution profiles.' }
    $index = @{}
    foreach ($prop in $m.tests.PSObject.Properties) {
        $t = $prop.Value
        if ($t.className -cnotmatch '^(\w+\.)+[A-Za-z_]\w*$' -or $t.method -cnotmatch '^[A-Za-z_]\w*$' -or
            $t.tier -notin @('PC','Device') -or $t.gate -notin @('None','Termux','Shizuku') -or
            $t.realGemma -isnot [bool] -or $t.realGemma -or
            ($t.tier -eq 'PC' -and ($t.sourceSet -notin @('test','testDebug') -or $t.gate -ne 'None')) -or
            ($t.tier -eq 'Device' -and $t.sourceSet -ne 'androidTest')) { throw "Unsupported test mapping: $($prop.Name)" }
            $name = ($t.className -split '\.')[-1]
        if ($prop.Name -cne "$name#$($t.method)") { throw "Incorrect test key: $($prop.Name)" }
        $package = $t.className.Substring(0, $t.className.LastIndexOf('.'))
        $source = Join-Path $gradleRoot ('app/src/{0}/java/{1}.kt' -f $t.sourceSet, $t.className.Replace('.','/'))
        $text = Get-Content -LiteralPath $source -Raw -Encoding UTF8
        if ($text -cnotmatch ('(?m)^package\s+' + [regex]::Escape($package) + '\s*$') -or
            $text -cnotmatch ('\bclass\s+' + [regex]::Escape($name) + '\b') -or
            $text -cnotmatch ('@Test(?:\([^\r\n]*\))?\s+(?:public\s+)?fun\s+' + [regex]::Escape($t.method) + '\s*\(')) {
            throw "Mapped @Test method not found: $($prop.Name) in $source"
        }
        if ($t.tier -eq 'Device' -and $text -match '(?im)^\s*@(?:Before|After|BeforeEach|AfterEach|BeforeClass|AfterClass|BeforeAll|AfterAll)\b') {
            throw "Device test class $name has indirect JUnit lifecycle methods requiring review; cannot establish setup/teardown safety by the manifest validator."
        }
        $index.Add($prop.Name, $t)
    }
    $ids = @{}; $references = @{}
    foreach ($c in $m.cases) {
        if ($c.chunk -notmatch '^(0\d|1[01])$' -or $c.supplementary -isnot [bool] -or
            $c.humanAcceptance -isnot [bool] -or $c.realGemma -isnot [bool] -or
            [string]::IsNullOrWhiteSpace($c.title) -or [string]::IsNullOrWhiteSpace($c.remaining) -or
            [string]::IsNullOrWhiteSpace($c.acceptance) -or $c.tests -isnot [array] -or
            $c.deviceSuitability -notin @('ExistingDeviceMethod','AndroidInstrumentationCandidate','PCJVMOnly','ModelMediated','OwnerManual','ConditionalHardwareOrPermission','UnmappedRequiresDesign') -or
            ($c.PSObject.Properties['devicePending'] -and $c.PSObject.Properties['devicePending'].Value -isnot [bool]) -or
            ($c.PSObject.Properties['devicePending'] -and $c.PSObject.Properties['devicePending'].Value -and
                (@($c.tests | Where-Object { $index[$_].tier -eq 'Device' }).Count -eq 0 -or $c.deviceSuitability -ne 'ExistingDeviceMethod')) -or
            [string]::IsNullOrWhiteSpace($c.suitabilityReason) -or [string]::IsNullOrWhiteSpace($c.devicePrerequisites) -or
            (@($c.tests | Where-Object { $index.ContainsKey($_) -and $index[$_].tier -eq 'Device' }).Count -gt 0 -and $c.deviceSuitability -ne 'ExistingDeviceMethod') -or
            ($c.realGemma -and $c.deviceSuitability -ne 'ModelMediated' -and $c.deviceSuitability -ne 'ExistingDeviceMethod') -or
            ($c.supplementary -and $c.id -notmatch '^[A-Z][A-Z0-9-]+$') -or
            (-not $c.supplementary -and $c.id -cnotmatch ('^T' + $c.chunk + '-\d{2}[a-z]?$')) -or
            $c.coverage -notin @('Automated','Hybrid','Partial','Manual','Unmapped') -or
            $c.automationClass -notin @('AUTOMATED','HYBRID','NOT IMPLEMENTED') -or
            [string]::IsNullOrWhiteSpace($c.completionGate) -or
            ($c.humanAcceptance -ne ($c.coverage -in @('Hybrid','Manual'))) -or
            (($c.tests.Count -gt 0) -ne ($c.coverage -in @('Automated','Hybrid','Partial')))) {
            throw "Invalid case: $($c.id)"
        }
        $expectedAutomationClass = switch ($c.coverage) {
            'Automated' { 'AUTOMATED' }
            'Hybrid' { 'HYBRID' }
            default { 'NOT IMPLEMENTED' }
        }
        $expectedCompletionGate = switch ($c.coverage) {
            'Automated' { 'ALL_MAPPED_METHODS_PASS' }
            'Hybrid' { 'ALL_MAPPED_METHODS_PASS_AND_OWNER_ACCEPTANCE' }
            'Partial' { 'COVERAGE_GAP_RESOLVED_AND_REQUIRED_TESTS_PASS' }
            'Manual' { 'OWNER_ACCEPTANCE_RECORDED' }
            'Unmapped' { 'TEST_DESIGNED_MAPPED_AND_REQUIRED_TESTS_PASS' }
        }
        if ($c.automationClass -cne $expectedAutomationClass -or $c.completionGate -cne $expectedCompletionGate) {
            throw "Automation classification/completion gate mismatch: $($c.id)"
        }
        $ids.Add($c.id, $c)
        $seen = @{}
        foreach ($key in $c.tests) {
            if (-not $index.ContainsKey($key) -or $seen.ContainsKey($key)) { throw "Unknown or repeated test $key in $($c.id)" }
            $seen[$key] = $true; $references[$key] = $true
        }
    }
    if ($references.Count -ne $index.Count) { throw 'Manifest contains unreferenced tests.' }
    $roadmap = Get-Content -LiteralPath (Join-Path $androidRoot '../docs/ANDROID_MCP_FEATURE_TEST_ROADMAP.md') -Raw -Encoding UTF8
    $pattern = '\*\*((?:T\d{2}-\d{2}[a-z]?|P5-\d{2})) \u2014 |(?m)^- \*\*(M6-\d{2}):\*\*'
    $roadIds = @([regex]::Matches($roadmap, $pattern) | ForEach-Object { $_.Groups[1].Value + $_.Groups[2].Value })
    $manifestIds = @($m.cases | Where-Object { $_.id -cmatch '^(T\d|P5-|M6-)' } | ForEach-Object { $_.id })
    if (@(Compare-Object ($roadIds | Sort-Object) ($manifestIds | Sort-Object) -CaseSensitive).Count) {
        throw 'Numbered roadmap/M6/P5 IDs differ from the manifest.'
    }
    if (@($m.cases | Where-Object { $_.id -cmatch '^T\d' -and $_.supplementary }).Count -or
        @($m.cases | Where-Object { $_.id -cmatch '^(P5-|M6-)' -and -not $_.supplementary }).Count) {
        throw 'Numbered/supplementary case classification overlaps.'
    }
    $numberedCases = @($m.cases | Where-Object { $_.id -cmatch '^T\d{2}-\d{2}[a-z]?$' -and -not $_.supplementary })
    $supplementaryCases = @($m.cases | Where-Object { $_.supplementary })
    $deviceCases = @($m.cases | Where-Object { @($_.tests | Where-Object { $index[$_].tier -eq 'Device' }).Count -gt 0 })
    if ($numberedCases.Count -ne 198 -or $m.cases.Count -ne (198 + $supplementaryCases.Count) -or
        @($deviceCases | Where-Object { $_.deviceSuitability -ne 'ExistingDeviceMethod' }).Count -gt 0 -or
        @($m.cases | Where-Object { $_.deviceSuitability -eq 'ExistingDeviceMethod' }).Count -ne $deviceCases.Count) {
        throw 'Manifest accounting or device-suitability classification is inconsistent.'
    }
    [pscustomobject]@{ data = $m; tests = $index; cases = $ids }
}

function Get-CaseStatus($Case, $Results) {
    if (-not $Case.tests.Count) { return 'NOT IMPLEMENTED' }
    $states = @($Case.tests | ForEach-Object { $Results[$_].status })
    foreach ($state in @('FAIL','BLOCKED','SKIPPED','NOT EXECUTED')) {
        if ($state -in $states) { return $state }
    }
    switch ($Case.automationClass) {
        'AUTOMATED' { return 'AUTOMATED' }
        'HYBRID' { return 'HYBRID' }
        default { return 'NOT IMPLEMENTED' }
    }
}

function Set-BatchStatus($Tests, [string]$Status, [string]$Reason) {
    foreach ($t in $Tests) { $t.status = $Status; $t.reason = $Reason }
}

function Get-SdkRoots {
    # local.properties takes precedence, matching this Gradle project's SDK resolution.
    $local = Join-Path $gradleRoot 'local.properties'
    if (Test-Path -LiteralPath $local) {
        $line = Get-Content -LiteralPath $local | Where-Object { $_ -match '^\s*sdk\.dir\s*=' } | Select-Object -First 1
        if ($line) {
            $sdk = (($line -split '=',2)[1].Trim() -replace '\\:', ':' -replace '\\\\','\')
            if (-not [IO.Path]::IsPathRooted($sdk)) { $sdk = Join-Path $gradleRoot $sdk }
            $sdk
        }
    }
    if ($env:ANDROID_HOME) { $env:ANDROID_HOME }
    if ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT }
    if ($env:LOCALAPPDATA) { Join-Path $env:LOCALAPPDATA 'Android/Sdk' }
}

function Find-Adb {
    foreach ($sdk in Get-SdkRoots) {
        $candidate = Join-Path $sdk 'platform-tools/adb.exe'
        if (Test-Path -LiteralPath $candidate -PathType Leaf) { return $candidate }
    }
    $tool = Get-Command adb.exe -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($tool) { return $tool.Source }
}

function Invoke-AdbProbe([string[]]$Arguments) {
    # Device probes are read-only. Do not persist full dumps (which can contain unrelated package data).
    $info = [Diagnostics.ProcessStartInfo]::new()
    $info.FileName = $adb
    $info.Arguments = ($Arguments | ForEach-Object { Quote-WindowsArg $_ }) -join ' '
    $info.UseShellExecute = $false
    $info.CreateNoWindow = $true
    $info.RedirectStandardOutput = $true
    $info.RedirectStandardError = $true
    $p = [Diagnostics.Process]::Start($info)
    try {
        $stdout = $p.StandardOutput.ReadToEndAsync()
        $stderr = $p.StandardError.ReadToEndAsync()
        if (-not $p.WaitForExit(45000)) {
            if (-not $p.HasExited) { $p.Kill() }
            throw 'A read-only ADB probe timed out.'
        }
        if ($p.ExitCode -eq 0) { $stdout.GetAwaiter().GetResult() -split '\r?\n' | Where-Object { $_ -ne '' } }
    } finally { $p.Dispose() }
}

function Get-S21 {
    $listing = @(Invoke-AdbProbe -Arguments @('devices','-l'))
    if ($listing -notcontains 'List of devices attached') { throw 'ADB devices query failed.' }
    $found = @(
        foreach ($line in $listing) {
            if ($line -cmatch '^([A-Za-z0-9_.:\[\]-]+)\s+device\s' -and $Matches[1] -notlike 'emulator-*') {
                $serial = $Matches[1]
                if ($DeviceSerial -and $serial -cne $DeviceSerial) { continue }
                $model = @(Invoke-AdbProbe @('-s',$serial,'shell','getprop','ro.product.model')) -join ''
                $maker = @(Invoke-AdbProbe @('-s',$serial,'shell','getprop','ro.product.manufacturer')) -join ''
                $qemu = @(Invoke-AdbProbe @('-s',$serial,'shell','getprop','ro.kernel.qemu')) -join ''
                if ($model -ceq 'SM-G991U' -and $maker -ieq 'samsung' -and $qemu -ne '1') {
                    [pscustomobject]@{ serial = $serial; model = $model; manufacturer = $maker }
                }
            }
        }
    )
    if ($found.Count -ne 1) { throw 'Need exactly one online Samsung SM-G991U in device state; use -DeviceSerial if ambiguous. No emulator or other model is accepted.' }
    $found[0]
}

function Get-DeviceValue([string[]]$ShellArgs) {
    @(Invoke-AdbProbe (@('-s',$device.serial,'shell') + $ShellArgs))
}

function Get-InstalledBase([string]$Package) {
    $paths = @(Get-DeviceValue @('pm','path','--user','0',$Package) | Where-Object { $_ -like 'package:*' })
    if ($paths.Count -eq 1 -and $paths[0] -cmatch '^package:(/[a-zA-Z0-9_./=+~-]+/base\.apk)$') { return $Matches[1] }
}

function Get-DeviceHash([string]$Path) {
    $line = @(Get-DeviceValue @('sha256sum',$Path)) -join ''
    if ($line -cmatch '^([A-Fa-f0-9]{64})\s') { return $Matches[1].ToUpperInvariant() }
}

function Test-ProviderGates($Tests) {
    foreach ($group in $Tests | Group-Object gate) {
        $reason = $null
        switch ($group.Name) {
            'Termux' {
                if (-not @(Get-DeviceValue @('pm','path','--user','0','com.termux')).Count) {
                    $reason = 'Termux com.termux is unavailable on user 0.'
                } elseif (-not @(Get-DeviceValue @('cmd','package','query-services','--components','--user','0',
                    '-n','com.termux/com.termux.app.RunCommandService') | Where-Object { $_ -match '^\s*com\.termux/' }).Count) {
                    $reason = 'Termux RUN_COMMAND service is not resolvable for user 0.'
                } else {
                    $pkg = @(Get-DeviceValue @('dumpsys','package',$appId))
                    # RUN_COMMAND is a dangerous permission. Inspect only the user-0 grant, never the requested list.
                    $dump = $pkg -join "`n"
                    if ($dump -notmatch '(?ms)^\s*User 0:([^\r\n]*(?:\r?\n(?![ \t]*User \d+:)[^\r\n]*)*)') {
                        $reason = 'Could not verify Gallery user-0 RUN_COMMAND permission.'
                    } else {
                        $user = $Matches[1]
                        if ($user -notmatch '(?m)^\s*com\.termux\.permission\.RUN_COMMAND:\s*granted=true(?:,|\s|$)') {
                            $reason = 'Gallery RUN_COMMAND permission is not verified as granted for user 0.'
                        }
                    }
                }
                if (-not $reason) { $checks.Add('Termux package and RUN_COMMAND grant verified. External-app configuration and utilities are checked in-band by the existing transport; not modified.') }
            }
            'Shizuku' {
                $managers = @(Get-DeviceValue @('cmd','package','query-receivers','--components','--user','0','-a','rikka.shizuku.intent.action.REQUEST_BINDER') | Where-Object { $_ -match '^\s*[\w.]+/' })
                if (-not $managers.Count -or -not @(Get-DeviceValue @('pidof','shizuku_server')).Count) {
                    $reason = 'Shizuku manager receiver or running shizuku_server was not found.'
                } else { $checks.Add('Shizuku manager and process found; binder and caller authorization are checked by existing JUnit assumptions before fixture I/O.') }
            }
        }
        if ($reason) { $checks.Add($reason); Set-BatchStatus $group.Group 'BLOCKED' $reason }
    }
}

function Format-Command([string]$Exe, [string[]]$Arguments) {
    '& ' + ((@($Exe) + $Arguments | ForEach-Object { "'" + $_.Replace("'", "''") + "'" }) -join ' ')
}

function Quote-WindowsArg([string]$Value) {
    # CommandLineToArgvW quoting. Never use this for cmd.exe's /c string.
    '"' + (($Value -replace '(\\*)"','$1$1\"') -replace '(\\+)$','$1$1') + '"'
}

function Invoke-Logged([string]$Label, [string]$Exe, [string[]]$Arguments, [string]$CmdString, [int]$TimeoutSeconds = 0) {
    $record = [pscustomobject]@{
        label=$Label; command=(Format-Command $Exe $Arguments); workingDirectory=$gradleRoot
        exitCode=$null; durationSeconds=$null; stdout="$Label.stdout.log"; stderr="$Label.stderr.log"
    }
    $commands.Add($record)
    $watch = [Diagnostics.Stopwatch]::StartNew()
    try {
        $file = $Exe
        $argumentLine = ($Arguments | ForEach-Object { Quote-WindowsArg $_ }) -join ' '
        if ($CmdString) { $file = $env:ComSpec; $argumentLine = '/d /v:off /s /c ' + $CmdString }
        $p = Start-Process -FilePath $file -ArgumentList $argumentLine -WorkingDirectory $gradleRoot -NoNewWindow -PassThru `
            -Wait:($TimeoutSeconds -eq 0) -RedirectStandardOutput (Join-Path $runPath $record.stdout) `
            -RedirectStandardError (Join-Path $runPath $record.stderr)
        try {
            if ($TimeoutSeconds -gt 0 -and -not $p.WaitForExit($TimeoutSeconds * 1000)) {
                if (-not $p.HasExited) { $p.Kill(); $p.WaitForExit() }
                $record.exitCode = 124
                $runnerErrors.Add("$Label exceeded host wait limit. Only the local ADB client was stopped; verify device state before retrying.")
            } else { $record.exitCode = $p.ExitCode }
        } finally { $p.Dispose() }
    } finally { $record.durationSeconds = [math]::Round($watch.Elapsed.TotalSeconds,3) }
    $record
}

function Invoke-GradleBatch([string]$Label, [string[]]$Tasks, [string]$Init) {
    # Relative wrapper name and fixed task names only enter cmd. The user output path is never cmd source.
    $previous = $env:ANDROID_MCP_RUN_PATH
    try {
        $env:ANDROID_MCP_RUN_PATH = $runPath
        $argsForLog = $Tasks + $gradleOptions
        $cmd = '.\gradlew.bat ' + ($argsForLog -join ' ')
        if ($Init) {
            $argsForLog += @('--init-script', $Init)
            $cmd += ' --init-script "%ANDROID_MCP_RUN_PATH%\pc.init.gradle"'
        }
        Invoke-Logged $Label '.\gradlew.bat' $argsForLog ('"' + $cmd + '"')
    } finally { $env:ANDROID_MCP_RUN_PATH = $previous }
}

function Write-JvmInit($Tests) {
    $filters = ($Tests | ForEach-Object { "'$($_.className).$($_.method)'" }) -join ",`n        "
    $initText = @"
// Generated from the selected manifest methods, equivalent to repeated Gradle --tests options.
gradle.projectsEvaluated {
    def app = gradle.rootProject.project(':app')
    app.tasks.withType(org.gradle.api.tasks.testing.Test).configureEach { task ->
        if (task.name == 'testShizukuDebugUnitTest') {
            task.setTestNameIncludePatterns([
                $filters
            ])
            def dir = new File(System.getenv('ANDROID_MCP_RUN_PATH'))
            task.reports.junitXml.required.set(true)
            task.reports.junitXml.outputLocation.set(new File(dir, 'pc-xml'))
            task.reports.html.required.set(true)
            task.reports.html.outputLocation.set(new File(dir, 'pc-html'))
            task.outputs.upToDateWhen { false }
            task.outputs.cacheIf { false }
        }
    }
}
"@
    $init = Join-Path $runPath 'pc.init.gradle'
    Set-Content -LiteralPath $init -Value $initText -Encoding ASCII
    $init
}

function New-Observation([string]$ClassName, [string]$Method, [string]$Status, $Seconds, [string]$Evidence, [string]$Reason = '') {
    [pscustomobject]@{ className=$ClassName; method=$Method; status=$Status; seconds=$Seconds; evidence=$Evidence; reason=$Reason }
}

function Read-JUnitXml([string]$File) {
    $settings = [Xml.XmlReaderSettings]::new()
    $settings.DtdProcessing = [Xml.DtdProcessing]::Prohibit
    $reader = [Xml.XmlReader]::Create($File, $settings)
    try { $xml = [Xml.XmlDocument]::new(); $xml.XmlResolver = $null; $xml.Load($reader) } finally { $reader.Dispose() }
    if ($xml.DocumentElement.LocalName -notin @('testsuite','testsuites')) { throw 'Not a JUnit report.' }
    foreach ($suite in $xml.SelectNodes('//testsuite')) {
        $skipped = $suite.GetAttribute('skipped')
        if ($skipped -match '^\d+$' -and [long]$skipped -ne $suite.SelectNodes('./testcase[skipped]').Count) {
            throw 'JUnit skipped count has no matching method records.'
        }
    }
    foreach ($node in $xml.SelectNodes('//testsuite/testcase')) {
        $status = if ($node.SelectSingleNode('failure|error')) { 'FAIL' } elseif ($node.SelectSingleNode('skipped')) { 'SKIPPED' } else { 'PASS' }
        $seconds = 0.0
        $duration = if ([double]::TryParse($node.GetAttribute('time'), [Globalization.NumberStyles]::Float,
            [Globalization.CultureInfo]::InvariantCulture, [ref]$seconds) -and $seconds -ge 0 -and -not [double]::IsInfinity($seconds)) { $seconds }
        New-Observation $node.GetAttribute('classname') $node.GetAttribute('name') $status $duration $File
    }
}

function Read-Instrumentation([string]$File) {
    # AndroidJUnitRunner sends a start bundle and a terminal bundle per method. Its outer
    # INSTRUMENTATION_CODE is not a test result. Ignore stream/stack text for classification.
    $packet = @{}; $active = @{}; $problems = [Collections.Generic.List[string]]::new()
    $observations = [Collections.Generic.List[object]]::new()
    $finished = $false; $count = $null
    foreach ($line in Get-Content -LiteralPath $File -Encoding UTF8) {
        if ($line -cmatch '^INSTRUMENTATION_STATUS: (class|test|numtests|stack|shortMsg)=(.*)$') {
            $packet[$Matches[1]] = $Matches[2]
        } elseif ($line -cmatch '^INSTRUMENTATION_STATUS_CODE: (-?\d+)$') {
            $code = [int]$Matches[1]
            if ($packet.ContainsKey('numtests') -and $packet.numtests -match '^\d+$') { $count = [int]$packet.numtests }
            if ($packet.ContainsKey('class') -and $packet.ContainsKey('test')) {
                $key = "$($packet.class)#$($packet.test)"
                $status = $null
                switch ($code) {
                    1 { if ($active.ContainsKey($key)) { $problems.Add("Repeated start: $key") }; $active[$key] = $true }
                    0 { $status = 'PASS' }
                    -1 { $status = 'FAIL' }
                    -2 { $status = 'FAIL' }
                    -3 { $status = 'SKIPPED' }
                    -4 { $status = 'SKIPPED' }
                }
                if ($status) {
                    if ($active.ContainsKey($key)) {
                        $reason = if ($status -eq 'SKIPPED' -and $packet.ContainsKey('stack')) {
                            ($packet.stack -split '\r?\n' | Where-Object { $_ -match 'AssumptionViolatedException|AssumptionViolated|assumption|skipping|skipped' } | Select-Object -First 1)
                        } else { '' }
                        if (-not $reason -and $status -eq 'SKIPPED') { $reason = 'Runner explicitly skipped/ignored; see raw instrumentation stream.' }
                        $observations.Add((New-Observation $packet.class $packet.test $status $null $File $reason))
                        $active.Remove($key)
                    } else { $problems.Add("Missing method start: $key") }
                }
            }
            $packet = @{}
        } elseif ($line -ceq 'INSTRUMENTATION_CODE: -1') { $finished = $true }
        elseif ($line -cmatch '^INSTRUMENTATION_(FAILED|ABORTED|RESULT: (shortMsg|longMsg)=)') {
            $problems.Add('Instrumentation reported an abort or runner-level error.')
        }
    }
    if (-not $finished -or $active.Count -or $count -ne $observations.Count) {
        $problems.Add('Instrumentation session incomplete, or reported method count differs from terminal evidence.')
    }
    [pscustomobject]@{ observations=@($observations.ToArray()); problems=@($problems.ToArray()) }
}


function Import-PriorRunEvidence([string[]]$Directories, $Rows, $Manifest, $CurrentGit) {
    if (-not $Directories -or -not $Directories.Count) { return 0 }
    $reportsRoot = [IO.Path]::GetFullPath((Join-Path $androidRoot 'build/reports/android-mcp-runs'))
    $separator = [IO.Path]::DirectorySeparatorChar
    $accepted = @{}
    $imported = 0
    foreach ($directory in $Directories) {
        $priorPath = [IO.Path]::GetFullPath($directory)
        if (-not $priorPath.StartsWith($reportsRoot + $separator, [StringComparison]::OrdinalIgnoreCase)) {
            throw "Prior run must be inside the Android MCP evidence root: $directory"
        }
        $summaryPath = Join-Path $priorPath 'summary.json'
        if (-not (Test-Path -LiteralPath $summaryPath -PathType Leaf)) { throw "Prior run summary missing: $summaryPath" }
        $summary = Get-Content -LiteralPath $summaryPath -Raw -Encoding UTF8 | ConvertFrom-Json
        if ($summary.schemaVersion -ne 1 -or $summary.variant -cne $variant -or
            $summary.git.branch -cne $CurrentGit.branch -or $summary.git.commit -cne $CurrentGit.commit -or
            @($summary.git.worktree).Count -ne 0 -or @($CurrentGit.worktree).Count -ne 0 -or
            -not $summary.tests) {
            throw "Prior run branch, commit, clean-worktree state, schema, or variant does not exactly match this run: $directory"
        }
        foreach ($prior in $summary.tests) {
            if ($prior.status -notin @('PASS','FAIL','SKIPPED') -or
                [string]::IsNullOrWhiteSpace($prior.className) -or [string]::IsNullOrWhiteSpace($prior.method) -or
                [string]::IsNullOrWhiteSpace($prior.evidence)) { continue }
            $classLeaf = $prior.className.Substring($prior.className.LastIndexOf('.') + 1)
            $key = "$classLeaf#$($prior.method)"
            if (-not $Manifest.tests.ContainsKey($key)) { continue }
            $mapping = $Manifest.tests[$key]
            if ($prior.className -cne $mapping.className -or $prior.method -cne $mapping.method -or
                $prior.tier -cne $mapping.tier) { continue }
            $target = @($Rows | Where-Object { $_.key -ceq $key -and ($AggregateOnly -or -not $_.selected) })
            if ($target.Count -ne 1) { continue }
            if ($accepted.ContainsKey($key)) {
                throw "Multiple prior runs supplied the same method; refusing ambiguous evidence: $key"
            }
            $evidenceFiles = @(([string]$prior.evidence -split '; ') | Where-Object { $_ })
            $observations = @()
            foreach ($evidenceFile in $evidenceFiles) {
                $fullEvidence = [IO.Path]::GetFullPath($evidenceFile)
                if (-not $fullEvidence.StartsWith($priorPath + $separator, [StringComparison]::OrdinalIgnoreCase) -or
                    -not (Test-Path -LiteralPath $fullEvidence -PathType Leaf)) {
                    throw "Prior evidence file is missing or outside its run directory: $evidenceFile"
                }
                if ($mapping.tier -eq 'PC') {
                    $observations += @(Read-JUnitXml $fullEvidence | Where-Object {
                        $_.className -ceq $mapping.className -and $_.method -ceq $mapping.method
                    })
                } else {
                    $parsed = Read-Instrumentation $fullEvidence
                    if ($parsed.problems.Count) { throw "Prior S21 instrumentation stream is incomplete or ambiguous: $fullEvidence" }
                    $observations += @($parsed.observations | Where-Object {
                        $_.className -ceq $mapping.className -and $_.method -ceq $mapping.method
                    })
                }
            }
            if ($observations.Count -ne 1 -or $observations[0].status -cne $prior.status) {
                throw "Prior summary does not match exactly one raw evidence result for $key."
            }
            $accepted[$key] = $true
            $target[0].status = $observations[0].status
            $target[0].reason = "Imported and revalidated exact-method evidence from $priorPath."
            $target[0].evidence = $observations[0].evidence
            $target[0].seconds = $observations[0].seconds
            $target[0].durationSource = if ($null -ne $observations[0].seconds) { 'prior raw JUnit XML' } else { 'prior raw AndroidJUnitRunner stream' }
            $imported++
        }
    }
    $imported
}

function Merge-Observations($Tests, $Observations) {
    $keys = [Collections.Generic.Dictionary[string,object]]::new([StringComparer]::Ordinal)
    foreach ($test in $Tests) { $keys.Add("$($test.className)#$($test.method)", $test) }
    foreach ($g in $Observations | Group-Object -CaseSensitive { "$($_.className)#$($_.method)" }) {
        if (-not $keys.ContainsKey($g.Name)) {
            $runnerErrors.Add("Unexpected result method: $($g.Name)")
            foreach ($row in $g.Group) { $unexpected.Add($row) }
            continue
        }
        $test = $keys[$g.Name]
        $states = @($g.Group.status)
        $test.evidence = (@($g.Group.evidence | Sort-Object -Unique) -join '; ')
        if ($g.Count -gt 1) { $runnerErrors.Add("Multiple terminal results for $($g.Name)") }
        if ('FAIL' -in $states) { $test.status = 'FAIL'; $test.reason = 'Runner reported a failed assertion or error.' }
        elseif ('SKIPPED' -in $states) {
            $test.status = 'SKIPPED'
            $skipReason = [string]$g.Group[0].reason
            $test.reason = if ($skipReason) { $skipReason } else { 'Runner explicitly skipped or ignored the method; see raw evidence.' }
        }
        elseif ($g.Count -eq 1) { $test.status = 'PASS'; $test.reason = 'Exact method passed in fresh runner evidence.' }
        else { $test.reason = 'Ambiguous duplicate pass evidence.' }
        if ($g.Count -eq 1) { $test.seconds = $g.Group[0].seconds; $test.durationSource = if ($null -ne $g.Group[0].seconds) { 'JUnit XML' } else { 'not emitted by AndroidJUnitRunner status stream' } }
    }
}

function Invoke-PcTests($Tests) {
    $init = Write-JvmInit $Tests
    $g = Invoke-GradleBatch 'pc-gradle' @($pcTask) $init
    $observations = @(
        if (Test-Path -LiteralPath (Join-Path $runPath 'pc-xml')) {
            foreach ($report in Get-ChildItem -LiteralPath (Join-Path $runPath 'pc-xml') -Filter 'TEST-*.xml' -File) {
                try { Read-JUnitXml $report.FullName } catch { $evidenceErrors.Add("Unreadable JUnit XML: $($report.Name)") }
            }
        }
    )
    Merge-Observations $Tests $observations
    if ($g.exitCode -ne 0 -and -not @($Tests | Where-Object status -eq 'FAIL').Count) {
        $runnerErrors.Add("JVM Gradle exit $($g.exitCode) without a mapped test failure; see pc-gradle logs.")
    }
    if (@($Tests | Where-Object status -eq 'NOT EXECUTED').Count) { $evidenceErrors.Add('One or more JVM methods lack unambiguous fresh result XML.') }
    if (-not (Test-Path -LiteralPath (Join-Path $runPath 'pc-html/index.html'))) { $evidenceErrors.Add('JVM HTML index not generated.') }
}

function Get-BuiltApk([string]$Relative, [string]$Package, [string]$Variant) {
    $directory = Join-Path $gradleRoot "app/build/outputs/apk/$Relative"
    $metadataPath = Join-Path $directory 'output-metadata.json'
    $meta = Get-Content -LiteralPath $metadataPath -Raw -Encoding UTF8 | ConvertFrom-Json
    if ($meta.applicationId -cne $Package -or $meta.variantName -cne $Variant -or $meta.elements.Count -ne 1 -or
        $meta.elements[0].outputFile -cnotmatch '^[A-Za-z0-9_.-]+\.apk$') { throw "Unexpected APK metadata for $Variant; no deployment." }
    $element = $meta.elements[0]; $apk = Join-Path $directory $element.outputFile
    $hash = (Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash
    $apks.Add([pscustomobject]@{ package=$Package; variant=$Variant; name=$element.outputFile; sha256=$hash; versionCode=$element.versionCode; versionName=$element.versionName })
    try { Copy-Item -LiteralPath $metadataPath -Destination (Join-Path $runPath "$Variant-apk-metadata.json") }
    catch { $evidenceErrors.Add("Could not copy $Variant APK metadata.") }
    [pscustomobject]@{ path=$apk; hash=$hash }
}

function Invoke-DeviceTests($Tests) {
    $script:adb = Find-Adb
    try {
        if (-not $adb) { throw 'ADB not found; configure the Android SDK platform-tools.' }
        $script:device = Get-S21
        $device | Add-Member NoteProperty android (@(Get-DeviceValue @('getprop','ro.build.version.release')) -join '')
        $device | Add-Member NoteProperty api (@(Get-DeviceValue @('getprop','ro.build.version.sdk')) -join '')
        $device | Add-Member NoteProperty abi (@(Get-DeviceValue @('getprop','ro.product.cpu.abi')) -join '')
        $device | Add-Member NoteProperty build (@(Get-DeviceValue @('getprop','ro.build.id')) -join '')
        if ($device.api -notmatch '^\d+$' -or [int]$device.api -lt 35 -or $device.abi -cne 'arm64-v8a' -or
            (@(Get-DeviceValue @('am','get-current-user')) -join '') -cne '0') { throw 'Expected S21 with API 35+, arm64-v8a and foreground user 0.' }
        if (-not (Get-InstalledBase $appId)) { throw "Expected single-APK $appId installed for user 0. Runner will not install or replace Gallery." }
        $checks.Add('Online S21 and installed user-0 Shizuku package verified; APK hash check follows assembly.')
        Test-ProviderGates $Tests
    } catch {
        $checks.Add($_.Exception.Message); Set-BatchStatus $Tests 'BLOCKED' $_.Exception.Message; return
    }
    $eligible = @($Tests | Where-Object status -ne 'BLOCKED')
    if (-not $eligible.Count) { return }
    $build = Invoke-GradleBatch 'device-gradle-build' $deviceTasks
    if ($build.exitCode -ne 0) {
        $runnerErrors.Add("Device APK assembly exit $($build.exitCode); see device-gradle-build logs.")
        Set-BatchStatus $eligible 'BLOCKED' 'Required APK assembly failed.'; return
    }
    $target = Get-BuiltApk 'shizuku/debug' $appId $variant
    $testApk = Get-BuiltApk 'androidTest/shizuku/debug' "$appId.test" "${variant}AndroidTest"
    try {
        $currentDevice = Get-S21
        if ($device.serial -cne $currentDevice.serial -or (@(Get-DeviceValue @('am','get-current-user')) -join '') -cne '0') {
            throw 'S21 selection or foreground user changed during assembly.'
        }
        $installed = Get-InstalledBase $appId
        if (-not $installed -or (Get-DeviceHash $installed) -cne $target.hash) {
            throw 'Installed Gallery APK hash missing or different from this build. Use the owner-approved signed in-place update separately; never uninstall or clear data.'
        }
        $checks.Add('Installed Gallery APK is byte-identical to the built Shizuku debug target.')
        Test-ProviderGates $eligible
    } catch { $checks.Add($_.Exception.Message); Set-BatchStatus $eligible 'BLOCKED' $_.Exception.Message; return }
    $eligible = @($eligible | Where-Object status -ne 'BLOCKED')
    if (-not $eligible.Count) { return }
    $prefix = @('-s',$device.serial)
    $classFilter = ($eligible | ForEach-Object { "$($_.className)#$($_.method)" }) -join ','
    if ($classFilter.Length -gt 12000) { throw 'Device filter exceeds the safe command-line size; reduce selection or add testFile batching.' }
    $installedTest = Get-InstalledBase "$appId.test"
    if (-not $installedTest -or (Get-DeviceHash $installedTest) -cne $testApk.hash) {
        $install = Invoke-Logged 'device-install-test-apk' $adb ($prefix + @('install','--user','0','-r','-t',$testApk.path)) -TimeoutSeconds 180
        if ($install.exitCode -ne 0) {
            $checks.Add('Test APK in-place deployment failed; no uninstall, downgrade or permission grant attempted.')
            Set-BatchStatus $eligible 'BLOCKED' 'Test APK could not be deployed safely; see install logs.'; return
        }
    } else { $checks.Add('Already installed test APK hash matches; installation skipped.') }
    $installed = Get-InstalledBase $appId
    $installedTest = Get-InstalledBase "$appId.test"
    if ((@(Get-DeviceValue @('am','get-current-user')) -join '') -cne '0' -or
        -not $installed -or (Get-DeviceHash $installed) -cne $target.hash -or
        -not $installedTest -or (Get-DeviceHash $installedTest) -cne $testApk.hash) {
        Set-BatchStatus $eligible 'BLOCKED' 'Foreground user, target APK or test APK changed or could not be verified before instrumentation.'; return
    }
    $run = Invoke-Logged 'device-instrumentation' $adb ($prefix + @('shell','am','instrument','--user','0','-w','-r',
        '-e','class',$classFilter,'-e','timeout_msec','180000',$component)) -TimeoutSeconds (90 + 180 * $eligible.Count)
    $parsed = Read-Instrumentation (Join-Path $runPath $run.stdout)
    Merge-Observations $eligible $parsed.observations
    foreach ($problem in $parsed.problems) { $runnerErrors.Add($problem) }
    if ($run.exitCode -ne 0) { $runnerErrors.Add("ADB instrumentation exit $($run.exitCode); see instrumentation logs.") }
    if (@($eligible | Where-Object status -eq 'NOT EXECUTED').Count) { $evidenceErrors.Add('One or more S21 methods lack exact terminal runner evidence.') }
}

function Format-Counts($Rows) {
    $counts = @($Rows | Group-Object status | Sort-Object Name | ForEach-Object { "$($_.Name)=$($_.Count)" })
    if ($counts.Count) { $counts -join ', ' } else { 'none' }
}

function Get-CaseLine($Case, $TestResults, [switch]$Plan) {
    $items = @($Case.tests | ForEach-Object {
        $t = $TestResults[$_]
        $state = if ($Plan -and $t.selected) { 'PLANNED' } else { $t.status }
        if (-not $Plan -and $t.reason -like 'Imported and revalidated exact-method evidence*') { $state += ' (prior evidence)' }
        $timing = if ($null -ne $t.seconds) { ", $($t.seconds)s" } else { '' }
        $why = if ($t.status -in @('BLOCKED','NOT EXECUTED') -and -not $Plan) { ": $($t.reason)" } else { '' }
        "$($t.key) [$($t.tier): $state$timing$why]"
    })
    $mapped = if ($items.Count) { $items -join '; ' } else { 'no executable mapping' }
    $mapped += " | S21 suitability=$($Case.deviceSuitability)"
    $gap = if ($Case.coverage -ne 'Automated') { " | $($Case.remaining)" } else { '' }
    $owner = if ($Case.humanAcceptance) { ' | owner acceptance' } else { '' }
    $model = if ($Case.realGemma) { ' | real Gemma acceptance (not run)' } else { '' }
    $pending = if ($Case.PSObject.Properties['devicePending'] -and $Case.devicePending) { ' | S21 evidence pending' } else { '' }
    "$($Case.id) $($Case.title) - $($Case.status) | automation=$($Case.automationClass) | completionGate=$($Case.completionGate) | $mapped$gap$owner$model$pending"
}

function Save-SummaryFile([string]$Name, [scriptblock]$Write) {
    try { & $Write (Join-Path $runPath $Name) }
    catch { $evidenceErrors.Add("Could not write $Name."); Write-Warning "Could not write $Name." }
}

try {
    $manifest = Import-Manifest
    if ($PendingDevice -and $Tier -ne 'Device') { throw '-PendingDevice requires -Tier Device.' }
    if ($AggregateOnly -and ($Tier -ne 'All' -or -not $PriorRunDirectory -or $DryRun -or $PendingDevice)) {
        throw '-AggregateOnly requires -Tier All, at least one -PriorRunDirectory, and cannot be combined with -DryRun or -PendingDevice.'
    }
    if ($AggregateOnly -and $selection -eq 'List') { throw '-AggregateOnly requires -Chunk, -TestId or -All.' }
    $selection = $PSCmdlet.ParameterSetName
    if ($PendingDevice -and $selection -eq 'List') { throw '-PendingDevice requires -Chunk, -TestId or -All.' }
    if ($selection -eq 'List') {
        if ($DryRun) { throw '-DryRun requires -Chunk, -TestId or -All.' }
        $numbered = @($manifest.data.cases | Where-Object { -not $_.supplementary })
        "ANDROID MCP MANIFEST: $($numbered.Count) numbered cases, $($manifest.data.cases.Count - $numbered.Count) supplementary, $($manifest.tests.Count) unique methods"
        foreach ($profile in @('PC','Device')) {
            $p = $manifest.data.profiles.$profile
            "$profile ($($p.location)): $($p.gradleTask) | $($p.prerequisites)"
        }
        foreach ($group in $numbered | Group-Object chunk) { "Chunk $($group.Name): $($group.Count) cases" }
        foreach ($c in $manifest.data.cases | Sort-Object supplementary, chunk, id) {
            $prefix = if ($c.supplementary) { 'Supplementary/' }
            "$prefix$($c.chunk) $($c.id) $($c.title) [automation=$($c.automationClass); gate=$($c.completionGate); owner=$($c.humanAcceptance); Gemma=$($c.realGemma)]"
            "  Acceptance: $($c.acceptance)"
            "  Device suitability [$($c.deviceSuitability)]: $($c.suitabilityReason)"
            "  Device prerequisites: $($c.devicePrerequisites)"
            if ($c.PSObject.Properties['devicePending'] -and $c.devicePending) { "  Device evidence: PENDING (eligible for -PendingDevice)." }
            "  Coverage: $($c.remaining)"
            foreach ($key in $c.tests) {
                $t = $manifest.tests[$key]
                "  $($t.tier)/$($t.sourceSet) $($t.className)#$($t.method) | $($manifest.data.gates.($t.gate))"
            }
        }
        exit 0
    }

    $invocation = Format-Command $PSCommandPath @()
    foreach ($paramName in $PSBoundParameters.Keys) {
        $value = $PSBoundParameters[$paramName]
        if ($value -is [Management.Automation.SwitchParameter]) {
            if ($value) { $invocation += " -$paramName" } else { $invocation += " -${paramName}:`$false" }
        } else {
            $quoted = (@($value) | ForEach-Object { "'" + ([string]$_).Replace("'","''") + "'" }) -join ','
            $invocation += " -$paramName $quoted"
        }
    }
    if ($selection -eq 'Chunk') { $Chunk = '{0:00}' -f [int]$Chunk }
    if ($selection -eq 'Test') {
        $TestId = @($TestId | ForEach-Object { $_ -split ',' } | ForEach-Object { $_.Trim() } | Where-Object { $_ })
        if (-not $TestId.Count) { throw 'Supply at least one roadmap test ID.' }
        foreach ($id in $TestId) { if (-not $manifest.cases.ContainsKey($id)) { throw "Unknown roadmap ID: $id" } }
    }
    $selectedCases = @($manifest.data.cases | Where-Object {
        $inScope = if ($selection -eq 'Test') { $_.id -in $TestId }
            else { ($selection -eq 'All' -or $_.chunk -eq $Chunk) -and ($IncludeSupplementary -or -not $_.supplementary) }
        $pendingMatch = -not $PendingDevice -or ($_.PSObject.Properties['devicePending'] -and $_.devicePending)
        $inScope -and $pendingMatch
    } | Sort-Object supplementary, chunk, id)
    $scope = switch ($selection) { 'Chunk' { "chunk-$Chunk" }; 'Test' { 'test-id' }; default { 'all' } }
    if ($PendingDevice) { $scope += '-pending-device' }
    $results = @{}
    foreach ($c in $selectedCases) {
        foreach ($key in $c.tests) {
            if (-not $results.ContainsKey($key)) {
                $t = $manifest.tests[$key]
                $selected = $Tier -eq 'All' -or $t.tier -eq $Tier
                $results[$key] = [pscustomobject]@{
                    key=$key; className=$t.className; method=$t.method; tier=$t.tier; sourceSet=$t.sourceSet
                    gate=$t.gate; selected=$selected; status='NOT EXECUTED'; evidence=$null; seconds=$null
                    reason= $(if ($selected) { 'No fresh exact-method result.' } else { "Excluded by -Tier $Tier." })
                    durationSource=$null
                    caseIds=(@($selectedCases | Where-Object { $key -in $_.tests } | ForEach-Object id) -join ';')
                }
            }
        }
    }
    $rows = @($results.Values | Sort-Object tier, key)
    $pc = @($rows | Where-Object { $_.selected -and $_.tier -eq 'PC' })
    $s21 = @($rows | Where-Object { $_.selected -and $_.tier -eq 'Device' })
    $cases = @($selectedCases | Select-Object *, @{n='status';e={'NOT EXECUTED'}})
    if ($DryRun) {
        "--- ANDROID MCP DRY RUN | $scope | tier=$Tier ---"
        'No Gradle, ADB/device probes, evidence writes or tests. Prerequisites are conditional, not yet evaluated.'
        if ($PriorRunDirectory) { "Prior evidence: $($PriorRunDirectory.Count) directory(s) supplied; validation occurs only during a real run." }
        if ($PendingDevice) { 'Selection filter: only cases with devicePending=true; previously accepted device coverage is excluded.' }
        if ($pc.Count) {
            "PC: one $pcTask batch ($($pc.Count) unique methods; exact Gradle test filters via generated init script)."
            foreach ($t in $pc) { "  $($t.className).$($t.method) <- $($t.caseIds)" }
        } else { 'PC: no batch.' }
        if ($s21.Count) {
            $target = if ($DeviceSerial) { $DeviceSerial } else { 'one online SM-G991U (auto-select)' }
            "S21: one local Gradle '$($deviceTasks -join ' ')' build; one AndroidJUnitRunner batch on $target ($($s21.Count) methods)."
            "  Requirements: $($manifest.data.profiles.Device.prerequisites)"
            foreach ($t in $s21) { "  $($t.className)#$($t.method) <- $($t.caseIds) | $($manifest.data.gates.($t.gate))" }
        } else { 'S21: no batch.' }
        foreach ($c in $cases) { $c.status = Get-CaseStatus $c $results; Get-CaseLine $c $results -Plan }
        '--- END ANDROID MCP DRY RUN ---'
        exit 0
    }

    if (-not $OutputDirectory) { $OutputDirectory = Join-Path $androidRoot 'build/reports/android-mcp-runs' }
    $base = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($OutputDirectory)
    $start = [DateTimeOffset]::Now
    $runId = '{0}-{1}-{2}' -f $start.ToString('yyyyMMdd-HHmmss'), $scope, [Guid]::NewGuid().ToString('N').Substring(0,8)
    $runPath = Join-Path $base $runId
    [void](New-Item -Path $runPath -ItemType Directory)
    $unexpected = [Collections.Generic.List[object]]::new()
    $git = [ordered]@{ branch='unknown'; commit='unknown'; worktree=@() }
    try {
        $git.branch = & git -C $androidRoot rev-parse --abbrev-ref HEAD
        if ($LASTEXITCODE -ne 0) { throw 'Git branch query failed.' }
        $git.commit = & git -C $androidRoot rev-parse HEAD
        if ($LASTEXITCODE -ne 0) { throw 'Git commit query failed.' }
        $git.worktree = @(& git -C $androidRoot status --porcelain=v1 --untracked-files=normal)
        if ($LASTEXITCODE -ne 0) { throw 'Git worktree status query failed.' }
    } catch { $evidenceErrors.Add('Could not record complete Git metadata.') }

    if ($PriorRunDirectory) {
        $importedCount = Import-PriorRunEvidence $PriorRunDirectory $rows $manifest $git
        $checks.Add("Imported and revalidated $importedCount exact-method result(s) from prior same-commit runs; no prior result was trusted from summary metadata alone.")
        if ($AggregateOnly) { $checks.Add("Aggregate-only mode: no Gradle, ADB, APK install, or device interaction was performed.") }
    }

    if ($AggregateOnly) {
        $checks.Add('Aggregate-only mode: execution intentionally skipped; case status is derived solely from imported, revalidated prior-run evidence.')
    } elseif ($pc.Count -or $s21.Count) {
        $environmentBlock = $null
        if (-not (Test-Path -LiteralPath (Join-Path $gradleRoot 'gradlew.bat') -PathType Leaf)) {
            $environmentBlock = 'Gradle wrapper missing in Android/src.'
        } elseif (($env:JAVA_HOME -and -not (Test-Path -LiteralPath (Join-Path $env:JAVA_HOME 'bin/java.exe'))) -or
            (-not $env:JAVA_HOME -and -not (Get-Command java.exe -CommandType Application -ErrorAction SilentlyContinue))) {
            $environmentBlock = 'Java unavailable to the wrapper. Set JAVA_HOME to a compatible JDK or add java.exe to PATH.'
        }
        if ($environmentBlock) { $checks.Add($environmentBlock); Set-BatchStatus ($pc + $s21) 'BLOCKED' $environmentBlock }
        else {
            if ($pc.Count) {
                try { Invoke-PcTests $pc }
                catch { $runnerErrors.Add("PC batch error: $($_.Exception.Message)") }
            }
            if ($s21.Count) {
                $mutex = [Threading.Mutex]::new($false, 'Local\AndroidMcpRoadmap_S21')
                $ownsMutex = $false
                try {
                    try { $ownsMutex = $mutex.WaitOne(0) } catch [Threading.AbandonedMutexException] { $ownsMutex = $true }
                    if ($ownsMutex) { Invoke-DeviceTests $s21 }
                    else { Set-BatchStatus $s21 'BLOCKED' 'An Android MCP S21 run is already in progress.' }
                } catch { $runnerErrors.Add("S21 batch error: $($_.Exception.Message)") }
                finally { if ($ownsMutex) { $mutex.ReleaseMutex() }; $mutex.Dispose() }
            } else { $checks.Add('No selected S21 methods; no ADB commands run.') }
        }
    } else { $checks.Add('No executable methods selected; neither Gradle nor ADB was invoked.') }

    foreach ($c in $cases) { $c.status = Get-CaseStatus $c $results }
    $failed = 'FAIL' -in $cases.status
    $incomplete = @($cases | Where-Object { $_.status -notin @('AUTOMATED','OWNER ACCEPTED') }).Count -gt 0
    $executionIncomplete = @($rows | Where-Object { $_.selected -and $_.status -in @('BLOCKED','SKIPPED','NOT EXECUTED') }).Count -gt 0
    function Get-RunExitCode {
        if ($runnerErrors.Count -or $evidenceErrors.Count) { return 3 }
        if ($failed) { return 1 }
        if ($executionIncomplete -or ($incomplete -and -not $AllowIncomplete)) { return 2 }
        return 0
    }
    function New-SummaryText {
        @(
            '--- BEGIN ANDROID MCP TEST RUN ---'
            "Run: $runId | $($start.ToString('o')) | tier=$Tier | variant=$variant"
            "Git: $($git.branch) / $($git.commit) | worktree entries: $($git.worktree.Count)"
            if ($device) { "S21: $($device.model) | Android $($device.android) API $($device.api) | $($device.abi) | build $($device.build)" }
            else { 'S21: not identified for this run' }
            "PC methods: $(Format-Counts @($rows | Where-Object tier -eq 'PC'))"
            "S21 methods: $(Format-Counts @($rows | Where-Object tier -eq 'Device'))"
            "Numbered cases: $(Format-Counts @($cases | Where-Object { -not $_.supplementary }))"
            "Supplementary: $(Format-Counts @($cases | Where-Object supplementary))"
            'CASE RESULTS AND COVERAGE GAPS'
            foreach ($c in $cases) { Get-CaseLine $c $results }
            if ($unexpected.Count) {
                'UNEXPECTED TEST RESULTS (not credited to cases)'
                foreach ($o in $unexpected) { "  $($o.className)#$($o.method) - $($o.status)" }
            }
            'PREFLIGHT'
            if ($checks.Count) { $checks | ForEach-Object { "  $_" } } else { '  No provider checks required.' }
            'COMMANDS (from Android/src; full filters, paths and arguments in JSON and pc.init.gradle)'
            foreach ($cmd in $commands) {
                if ($cmd.label -like '*gradle*') { "  $($cmd.command) | exit=$($cmd.exitCode) | $($cmd.durationSeconds)s" }
                else { "  $($cmd.label) | exit=$($cmd.exitCode) | $($cmd.durationSeconds)s" }
            }
            if ($runnerErrors.Count) { $runnerErrors | ForEach-Object { "Runner issue: $_" } }
            if ($evidenceErrors.Count) { $evidenceErrors | ForEach-Object { "Evidence issue: $_" } }
            "Evidence: $runPath"
            if ($failed) { 'Assessment: at least one required test failed.' }
            elseif ($incomplete) { 'Assessment: coverage incomplete; do not close the roadmap chunk.' }
            elseif ($runnerErrors.Count -or $evidenceErrors.Count) { 'Assessment: selected method outcomes are retained, but runner/evidence issues prevent a clean run.' }
            else { 'Assessment: all selected requirements are supported by current evidence; this does not waive roadmap acceptance gates.' }
            "Exit: $(Get-RunExitCode) | AllowIncomplete=$([bool]$AllowIncomplete)"
            '--- END ANDROID MCP TEST RUN ---'
        ) -join [Environment]::NewLine
    }
    Save-SummaryFile 'test-results.csv' {
        param($file)
        $csvRows = @($rows) + @($unexpected.ToArray() | Select-Object *, @{n='tier';e={'Unexpected'}}, @{n='reason';e={'Unmapped runner result'}})
        if ($csvRows.Count) {
            $csvRows | Select-Object key,caseIds,tier,sourceSet,className,method,selected,status,seconds,reason,evidence | Export-Csv -NoTypeInformation -Encoding UTF8 -LiteralPath $file
        } else { Set-Content -LiteralPath $file -Encoding UTF8 -Value 'key,caseIds,tier,sourceSet,className,method,selected,status,seconds,reason,evidence' }
    }
    Save-SummaryFile 'summary.md' { param($file); Set-Content -LiteralPath $file -Encoding UTF8 -Value @('```text', (New-SummaryText), '```') }
    Save-SummaryFile 'summary.json' {
        param($file)
        [ordered]@{
            schemaVersion=1; runId=$runId; start=$start.ToString('o'); end=[DateTimeOffset]::Now.ToString('o')
            scope=$scope; tier=$Tier; pendingDeviceOnly=[bool]$PendingDevice; aggregationOnly=[bool]$AggregateOnly; variant=$variant; invocation=$invocation; invocationDirectory=(Get-Location).Path
            gradleDirectory=$gradleRoot; git=$git; device=$device; apks=$apks.ToArray(); prerequisites=$checks.ToArray()
            commands=$commands.ToArray(); cases=$cases; tests=$rows; unexpectedTests=$unexpected.ToArray()
            runnerErrors=$runnerErrors.ToArray(); evidenceErrors=$evidenceErrors.ToArray(); allowIncomplete=[bool]$AllowIncomplete
            exitCode=(Get-RunExitCode)
        } | ConvertTo-Json -Depth 12 | Set-Content -LiteralPath $file -Encoding UTF8
    }
    $summary = New-SummaryText
    if ($CopySummary) {
        try { Set-Clipboard -Value $summary } catch { Write-Warning 'Clipboard unavailable. Copy the stdout report instead.' }
    }
    Write-Output $summary
    exit (Get-RunExitCode)
} catch {
    [Console]::Error.WriteLine("Android MCP runner: $($_.Exception.Message)")
    exit 3
}
