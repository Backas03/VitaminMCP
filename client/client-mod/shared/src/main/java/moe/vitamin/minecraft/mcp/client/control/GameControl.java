package moe.vitamin.minecraft.mcp.client.control;

import java.util.concurrent.CompletableFuture;
import moe.vitamin.minecraft.mcp.client.input.InputOutcome;
import moe.vitamin.minecraft.mcp.client.input.InputScript;
import moe.vitamin.minecraft.mcp.client.record.Recorder;
import moe.vitamin.minecraft.mcp.contract.client.ActRelease;
import moe.vitamin.minecraft.mcp.contract.client.ActRequest;
import moe.vitamin.minecraft.mcp.contract.client.ActResult;
import moe.vitamin.minecraft.mcp.contract.client.ClientDiagnostics;
import moe.vitamin.minecraft.mcp.contract.client.ClientHello;
import moe.vitamin.minecraft.mcp.contract.client.ClientState;
import moe.vitamin.minecraft.mcp.contract.client.DiagnosticsQuery;
import moe.vitamin.minecraft.mcp.contract.client.RecordRequest;
import moe.vitamin.minecraft.mcp.contract.client.Recording;
import moe.vitamin.minecraft.mcp.contract.client.RejoinReply;
import moe.vitamin.minecraft.mcp.contract.client.RejoinRequest;
import moe.vitamin.minecraft.mcp.contract.client.Screenshot;
import moe.vitamin.minecraft.mcp.contract.client.ScreenshotRequest;
import moe.vitamin.minecraft.mcp.contract.client.WaitReply;
import moe.vitamin.minecraft.mcp.contract.client.WaitRequest;

public interface GameControl {

    void authenticated();

    ClientHello hello();

    Screenshot screenshot(ScreenshotRequest request);

    ClientState look();

    ClientDiagnostics diagnose(DiagnosticsQuery query);

    WaitReply await(WaitRequest request);

    ActResult act(ActRequest request);

    void release(ActRelease request);

    RejoinReply rejoin(RejoinRequest request);

    Recording record(RecordRequest request);

    Recording stopRecording(String id);

    Recorder.Reel recorded(String id);

    GameState state();

    CompletableFuture<InputOutcome> input(InputScript script);

    CompletableFuture<WindowPicture> window();

    String inOneLine(String text);

    void quit();
}
