package com.nocturne.music.playback.potoken

/**
 * The page a PoToken browser loads: the BgUtils-style BotGuard client whose `runBotGuard`, `createPoTokenMinter`
 * and `obtainPoToken` the minter drives. One copy for the phone's WebView.
 */
const val PO_TOKEN_HTML = "<!DOCTYPE html>\n<html lang=\"en\"><head><title></title><script>\n" +
    "    /* BotGuard client for generating poTokens. BgUtils v3.2.0 patterns. */\n" +
    "    var bgVmFunctions = null;\n" +
    "    var bgVm = null;\n" +
    "    var bgProgram = null;\n" +
    "    var poTokenMinter = null;\n" +
    "    function loadBotGuard(challengeData) {\n" +
    "      bgVm = window[challengeData.globalName];\n" +
    "      bgProgram = challengeData.program;\n" +
    "      bgVmFunctions = null;\n" +
    "      if (!bgVm) throw new Error('[BotGuardClient]: VM not found in the global object');\n" +
    "      if (!bgVm.a) throw new Error('[BotGuardClient]: Could not load program');\n" +
    "      var vmFunctionsCallback = function (asyncSnapshotFunction, shutdownFunction, passEventFunction) {\n" +
    "        bgVmFunctions = { asyncSnapshotFunction: asyncSnapshotFunction, shutdownFunction: shutdownFunction, passEventFunction: passEventFunction };\n" +
    "      };\n" +
    "      try {\n" +
    "        bgVm.a(bgProgram, vmFunctionsCallback, true, undefined, function () {}, [ [], [] ]);\n" +
    "      } catch (e) {\n" +
    "        throw new Error('[BotGuardClient]: Failed to execute program: ' + e.message);\n" +
    "      }\n" +
    "      return new Promise(function (resolve, reject) {\n" +
    "        var attempts = 0;\n" +
    "        var maxAttempts = 10000;\n" +
    "        var checkInterval = setInterval(function () {\n" +
    "          if (bgVmFunctions && bgVmFunctions.asyncSnapshotFunction) {\n" +
    "            clearInterval(checkInterval);\n" +
    "            resolve({ vmFunctions: bgVmFunctions, vm: bgVm, program: bgProgram });\n" +
    "          } else if (attempts >= maxAttempts) {\n" +
    "            clearInterval(checkInterval);\n" +
    "            reject(new Error('[BotGuardClient]: Timeout waiting for asyncSnapshotFunction'));\n" +
    "          }\n" +
    "          attempts++;\n" +
    "        }, 1);\n" +
    "      });\n" +
    "    }\n" +
    "    function snapshot(botguard, args) {\n" +
    "      return new Promise(function (resolve, reject) {\n" +
    "        if (!botguard.vmFunctions || !botguard.vmFunctions.asyncSnapshotFunction) {\n" +
    "          return reject(new Error('[BotGuardClient]: Async snapshot function not found'));\n" +
    "        }\n" +
    "        try {\n" +
    "          botguard.vmFunctions.asyncSnapshotFunction(\n" +
    "            function (response) { resolve(response); },\n" +
    "            [ args.contentBinding, args.signedTimestamp, args.webPoSignalOutput, args.skipPrivacyBuffer ]\n" +
    "          );\n" +
    "        } catch (e) {\n" +
    "          reject(new Error('[BotGuardClient]: Snapshot failed: ' + e.message));\n" +
    "        }\n" +
    "      });\n" +
    "    }\n" +
    "    function runBotGuard(challengeData) {\n" +
    "      var interpreterJavascript = challengeData.interpreterJavascript.privateDoNotAccessOrElseSafeScriptWrappedValue;\n" +
    "      if (interpreterJavascript) {\n" +
    "        new Function(interpreterJavascript)();\n" +
    "      } else {\n" +
    "        throw new Error('[BotGuardClient]: Could not load VM - no interpreter JavaScript');\n" +
    "      }\n" +
    "      var webPoSignalOutput = [];\n" +
    "      return loadBotGuard({ globalName: challengeData.globalName, program: challengeData.program })\n" +
    "        .then(function (botguard) {\n" +
    "          return snapshot(botguard, { webPoSignalOutput: webPoSignalOutput });\n" +
    "        })\n" +
    "        .then(function (botguardResponse) {\n" +
    "          return { webPoSignalOutput: webPoSignalOutput, botguardResponse: botguardResponse };\n" +
    "        });\n" +
    "    }\n" +
    "    async function createPoTokenMinter(webPoSignalOutput, integrityToken) {\n" +
    "      var getMinter = webPoSignalOutput[0];\n" +
    "      if (!getMinter) throw new Error('PMD:Undefined - webPoSignalOutput[0] is not defined');\n" +
    "      if (typeof getMinter !== 'function') throw new Error('PMD:NotFunction - webPoSignalOutput[0] is not a function');\n" +
    "      var mintCallback;\n" +
    "      try {\n" +
    "        var minterResult = getMinter(integrityToken);\n" +
    "        if (minterResult && typeof minterResult.then === 'function') {\n" +
    "          mintCallback = await minterResult;\n" +
    "        } else {\n" +
    "          mintCallback = minterResult;\n" +
    "        }\n" +
    "      } catch (e) {\n" +
    "        throw new Error('GMC:Failed - getMinter() threw: ' + e.message);\n" +
    "      }\n" +
    "      if (!mintCallback) throw new Error('APF:Undefined - mintCallback is undefined');\n" +
    "      if (typeof mintCallback !== 'function') throw new Error('APF:NotFunction - mintCallback is not a function');\n" +
    "      poTokenMinter = mintCallback;\n" +
    "    }\n" +
    "    async function obtainPoToken(identifier) {\n" +
    "      if (!poTokenMinter) throw new Error('MNT:NotInit - poTokenMinter was not initialized');\n" +
    "      var result;\n" +
    "      try {\n" +
    "        var mintResult = poTokenMinter(identifier);\n" +
    "        if (mintResult && typeof mintResult.then === 'function') {\n" +
    "          result = await mintResult;\n" +
    "        } else {\n" +
    "          result = mintResult;\n" +
    "        }\n" +
    "      } catch (e) {\n" +
    "        throw new Error('MNT:Failed - mintCallback() threw: ' + e.message);\n" +
    "      }\n" +
    "      if (!result) throw new Error('YNJ:Undefined - mint result is undefined');\n" +
    "      if (!(result instanceof Uint8Array)) throw new Error('ODM:Invalid - result is not Uint8Array');\n" +
    "      return result;\n" +
    "    }\n" +
    "</script></head><body></body></html>\n"

/** The public key and request key the web player's BotGuard requests use; every minter sends these. */
object BotGuardKeys {
    const val GOOGLE_API_KEY = "AIzaSyDyT5W0Jh49F30Pqqtyfdf7pDLFKLJoAnw"
    const val REQUEST_KEY = "O43z0dpjhgX20SCx4KAo"
}
