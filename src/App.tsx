import { GamePane } from "./components/GamePane";
import { ProjectPanel } from "./components/ProjectPanel";

export default function App() {
  const showProject = () => document.getElementById("project")?.scrollIntoView();
  return (
    <main className="lg:grid lg:h-dvh lg:grid-cols-[min(56.500dvh,46vw)_minmax(0,1fr)]">
      <div className="h-svh lg:h-dvh">
        <GamePane onShowProject={showProject} />
      </div>
      <div className="lg:h-dvh lg:overflow-y-auto">
        <ProjectPanel />
      </div>
    </main>
  );
}
