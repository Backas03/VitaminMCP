import json
import sys
from pathlib import Path

LAUNCH = [
    "playerOnlineWithABotOfTheSameName",
    "aNewStartAfterAToldFailure",
    "joiningThatOutlastsACallIsNotNotOnServer",
    "quickPlayReady",
    "quickPlayPictureShowsBothMarkers",
    "notOnServerAfterAKick",
    "stopEndsTheGame",
    "quickPlayLeavesServersDatUnchanged",
    "serverReady",
    "serverPictureShowsBothMarkers",
    "transferToAServerOutsideTheTicketIsRefused",
    "stopAfterTheTransfer",
    "serverLeavesServersDatUnchanged",
]
LINUX_ONLY = ["noDisplayIsRefused", "escapeStopsControl"]
ENDS = [
    name.format(how)
    for how in ("Closed", "Killed")
    for name in (
        "serverIs{}WhileTheLauncherPrepares",
        "serverIs{}OnceTheGameProcessIsStarted",
        "serverIs{}WhileTheGameJoins",
        "serverIs{}WhileTheGameIsPlayed",
        "serverIs{}WhileTheGameActs",
        "npxServerIs{}",
    )
]
PERSON = ["instanceIsMade", "noWindowWithoutATicket", "aGameAPersonStartedSurvives"]
RAISED = "raisedRightsAreRefused"
LEFT_OUT = ["aGameStartedByLoomSurvives", "quickPlayRest", "serverRest"]


def required(check, system):
    if check == "launch":
        return LAUNCH + (LINUX_ONLY if system == "Linux" else [])
    return {"launch-ends": ENDS, "launch-person": PERSON}[check]


def problems(check, system, record):
    results = record.get("checks", {})
    found = [f"failed: {name}" for name in record["failed"]]
    known = {*required(check, system), *required(check, "Linux"), *LEFT_OUT, RAISED}
    found += [f"{name} is not in the list of {check}"
              for name in [*results, *record.get("skipped", {})] if name not in known]
    for name in required(check, system):
        if name not in results:
            found.append(f"{name} did not run")
        elif results[name] != "passed":
            found.append(f"{name}: {results[name]}")
    if system == "Windows" and (RAISED in results or RAISED in record.get("skipped", {})):
        found.append(f"{RAISED} is in the record: the run was not at medium integrity")
    return found


def main(check, system, file):
    if not Path(file).is_file():
        print(f"no record of the run: {file}", file=sys.stderr)
        return 1
    found = problems(check, system, json.loads(Path(file).read_text(encoding="utf-8")))
    for problem in found:
        print(problem, file=sys.stderr)
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main(*sys.argv[1:]))
